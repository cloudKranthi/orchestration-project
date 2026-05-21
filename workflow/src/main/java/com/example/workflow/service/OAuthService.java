package com.example.workflow.service;

import org.springframework.http.HttpHeaders;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import com.example.workflow.Repository.OAuthProviderRepository;
import com.example.workflow.Repository.UserOAuthConfigRepository;
import com.example.workflow.Repository.UserRepository;
import com.example.workflow.exception.BusinessException;
import com.example.workflow.model.OAuthMap;
import com.example.workflow.model.OAuthProviderConfig;
import com.example.workflow.model.OAuthStatus;
import com.example.workflow.model.UserEntity;
import com.example.workflow.model.UserOAuthConfig;
import com.example.workflow.utils.CryptoUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
// REMOVED: @RequiredArgsConstructor to prevent Lombok/compiler initialization clashing
public class OAuthService {
    private final UserOAuthConfigRepository userOAuthConfigRepository;
    private final OAuthProviderRepository oAuthProviderRepository;
    private final UserRepository userRepository;
    private final Scheduler scheduler;
    private final CryptoUtils cryptoUtils;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Value("${app.jwt.redirect-url}")
    private String redirectUrl;

    // FIXED: Explicitly defined constructor guarantees Java maps cryptoUtils and all variables cleanly
    public OAuthService(
            UserOAuthConfigRepository userOAuthConfigRepository,
            OAuthProviderRepository oAuthProviderRepository,
            UserRepository userRepository,
            Scheduler scheduler,
            CryptoUtils cryptoUtils,
            RestTemplate restTemplate,
            ObjectMapper objectMapper) {
        this.userOAuthConfigRepository = userOAuthConfigRepository;
        this.oAuthProviderRepository = oAuthProviderRepository;
        this.userRepository = userRepository;
        this.scheduler = scheduler;
        this.cryptoUtils = cryptoUtils;
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    public void create_OauthProvider(String provider, String clientId, String clientSecret) {
        OAuthProviderConfig oauth = oAuthProviderRepository.findByProvider(provider).orElse(null);
        if (oauth != null) {
            throw new BusinessException("Already OAuthProvider present for this provider ", HttpStatus.BAD_GATEWAY);
        }
        String tokenUrl = OAuthMap.map.get(provider);
        if (tokenUrl == null) {
            log.error("No such provider present in Map");
            return;
        }
        try{
        // Explicitly using class context assignment references
        clientId = this.cryptoUtils.encrypt(clientId);
        clientSecret = this.cryptoUtils.encrypt(clientSecret);

        OAuthProviderConfig oAuthProviderConfig = new OAuthProviderConfig();
        oAuthProviderConfig.setClientId(clientId);
        oAuthProviderConfig.setClientSecret(clientSecret);
        oAuthProviderConfig.setProvider(provider);
        oAuthProviderConfig.setRedirectUrl(redirectUrl);
        oAuthProviderConfig.setTokenUrl(tokenUrl);
        oAuthProviderRepository.save(oAuthProviderConfig);
        }catch(Exception e){
            throw new RuntimeException(e.getMessage());
        }
    }

    @Transactional
    public void create_UserOAuthConfig(String provider, String code) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        UserEntity user = userRepository.findByEmail(email).orElseThrow();

        OAuthProviderConfig oAuthProviderConfig = oAuthProviderRepository.findByProvider(provider).orElse(null);
        if (oAuthProviderConfig == null) {
            throw new RuntimeException("No such OAuth provider present");
        }

        UserOAuthConfig user_config = userOAuthConfigRepository.findByUserAndProviderAndStatus(user, provider, OAuthStatus.ACTIVE).orElse(null);
        if (user_config != null) {
            throw new BusinessException("Already UserOAuthConfig of this provider present ", HttpStatus.BAD_REQUEST);
        }
        try{
        String clientId = this.cryptoUtils.decrypt(oAuthProviderConfig.getClientId());
        String clientSecret = cryptoUtils.decrypt(oAuthProviderConfig.getClientSecret());

        
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("grant_type", "authorization_code");
            map.add("code", code);
            map.add("client_id", clientId);
            map.add("client_secret", clientSecret);

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(map, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(oAuthProviderConfig.getTokenUrl(), request, String.class);

            JsonNode config = objectMapper.readTree(response.getBody());
            
            String accessToken = config.path("access_token").asText();
            String refreshToken = config.path("refresh_token").asText();
            Integer expiryTime = config.path("expires_in").asInt(3600);

            UserOAuthConfig userOAuthConfig = new UserOAuthConfig();
            userOAuthConfig.setAccessToken(this.cryptoUtils.encrypt(accessToken));
            userOAuthConfig.setRefreshToken(this.cryptoUtils.encrypt(refreshToken));
            userOAuthConfig.setUser(user);
            userOAuthConfig.setProvider(provider);
            userOAuthConfig.setExpiredAt(expiryTime);
            userOAuthConfig.setStatus(OAuthStatus.ACTIVE);

            userOAuthConfigRepository.save(userOAuthConfig);
            
            LocalDateTime exp = LocalDateTime.now().plusSeconds(userOAuthConfig.getExpiredAt());
            JobDetail job = JobBuilder.newJob(TokenRefreshJob.class)
                    .withIdentity("workflowjob-" + userOAuthConfig.getId(), "TokenRefreshGroup")
                    .usingJobData("userOAuthConfigId", userOAuthConfig.getId().toString())
                    .usingJobData("provider", userOAuthConfig.getProvider().toUpperCase())
                    .build();
                    
            Trigger trigger = TriggerBuilder.newTrigger()
                    .withIdentity("trigger-" + userOAuthConfig.getId(), "TokenRefreshGroup")
                    .startAt(Date.from(exp.atZone(ZoneId.systemDefault()).toInstant()))
                    .build();
            
            scheduler.scheduleJob(job, trigger);
            log.info("[SUCCESS] Connection linked and saved for provider: {}", provider);

        } catch (Exception e) {
            log.error("[HANDSHAKE FAILED] Error processing token exchange", e);
            throw new BusinessException("Failed to exchange token: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Transactional
    public ResponseEntity<String> TokensExtraction(UserOAuthConfig userOAuthConfig) {
        try {
            OAuthProviderConfig oAuthProviderConfig = oAuthProviderRepository.findByProvider(userOAuthConfig.getProvider()).orElse(null);
            if (oAuthProviderConfig == null) {
                throw new BusinessException("No such oAuthProvider present", HttpStatus.NOT_FOUND);
            }
            String clientId = this.cryptoUtils.decrypt(oAuthProviderConfig.getClientId());
            String clientSecret = this.cryptoUtils.decrypt(oAuthProviderConfig.getClientSecret());
            String RefreshToken = this.cryptoUtils.decrypt(userOAuthConfig.getRefreshToken());

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> map = new LinkedMultiValueMap<>();
            map.add("grant_type", "refresh_token");
            map.add("refresh_token", RefreshToken);
            map.add("client_id", clientId);
            map.add("client_secret", clientSecret);

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(map, headers);
            return restTemplate.postForEntity(oAuthProviderConfig.getTokenUrl(), request, String.class);

        } catch (Exception e) {
            throw new BusinessException("Failed to exchange token: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Transactional
    public void NextScheduler(UserOAuthConfig userOAuthConfig) {
        LocalDateTime exp = LocalDateTime.now().plusSeconds(userOAuthConfig.getExpiredAt());
        JobDetail job = JobBuilder.newJob(TokenRefreshJob.class)
                .withIdentity("workflowjob-" + userOAuthConfig.getId(), "TokenRefreshGroup")
                .usingJobData("userOAuthConfigId", userOAuthConfig.getId().toString())
                .usingJobData("provider", userOAuthConfig.getProvider().toUpperCase())
                .build();
                
        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + userOAuthConfig.getId(), "TokenRefreshGroup")
                .startAt(Date.from(exp.atZone(ZoneId.systemDefault()).toInstant()))
                .build();
        try {
            JobKey jobKey = job.getKey();
            if (scheduler.checkExists(jobKey)) {
                scheduler.deleteJob(jobKey);
            }
            scheduler.scheduleJob(job, trigger);
        } catch (Exception e) {
            log.error("Failed to map target Quartz trigger assignment details.", e);
        }
    }

    @Scheduled(cron = "0 * * * * *")
    @Transactional
    public void releaseUserOAuthConfig() {
        List<UserOAuthConfig> remaining = userOAuthConfigRepository.findByStatus(OAuthStatus.RETRY_FAILED);
        for (UserOAuthConfig user : remaining) {
            try {
                OAuthProviderConfig oAuthProviderConfig = oAuthProviderRepository.findByProvider(user.getProvider()).orElseThrow(() -> {
                    throw new BusinessException("No such user present", HttpStatus.NOT_FOUND);
                });
                
                ResponseEntity<String> response = TokensExtraction(user);
                JsonNode responseData = objectMapper.readTree(response.getBody());
                
                user.setAccessToken(this.cryptoUtils.encrypt(responseData.path("access_token").asText()));
                user.setRefreshToken(this.cryptoUtils.encrypt(responseData.path("refresh_token").asText()));
                user.setExpiredAt(responseData.path("expires_in").asInt(3600));
                user.setStatus(OAuthStatus.ACTIVE);
                userOAuthConfigRepository.save(user);
                
                NextScheduler(user);
                
            } catch (Exception e) {
                log.error("Cron self-healing retry run skipped for database row index identifier: {}", user.getId(), e);
            }
        }
    }
}