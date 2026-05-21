package com.example.workflow.service;

import java.time.LocalDateTime;
import java.util.UUID;

import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import com.example.workflow.Repository.OAuthProviderRepository;
import com.example.workflow.Repository.UserOAuthConfigRepository;
import com.example.workflow.Repository.UserRepository;
import com.example.workflow.exception.BusinessException;
import com.example.workflow.model.OAuthProviderConfig;
import com.example.workflow.model.OAuthStatus;
import com.example.workflow.model.UserEntity;
import com.example.workflow.model.UserOAuthConfig;
import com.example.workflow.utils.CryptoUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
@Slf4j
@RequiredArgsConstructor
public class TokenRefreshJob implements Job{
    private final OAuthProviderRepository oAuthProviderRepository;
    private final UserOAuthConfigRepository userOAuthConfigRepository;
    private final OAuthService  oAuthService;
    private final ObjectMapper objectMapper;
    private final UserRepository userRepository;
    private final CryptoUtils cryptoUtils;
    @Override
    @Transactional
    public void execute(JobExecutionContext context){
        
        
        String userAuthString =context.getMergedJobDataMap().getString("userOAuthConfigId");
        UUID userAuthId=UUID.fromString(userAuthString);
        UserOAuthConfig userAuth=userOAuthConfigRepository.findById(userAuthId).orElse(null);
        if(userAuth==null){      
            throw new BusinessException("No such UserAuthConfig present",HttpStatus.NOT_FOUND);
        }
        String provider=context.getMergedJobDataMap().getString("provider");
        OAuthProviderConfig oAuthProviderConfig=oAuthProviderRepository.findByProvider(provider).orElse(null);
        
        if(oAuthProviderConfig==null){
            throw new BusinessException("No such provider present", HttpStatus.NOT_FOUND);
        }
        try{
        ResponseEntity<String> response=oAuthService.TokensExtraction(userAuth);
        JsonNode responseData=objectMapper.readTree(response.getBody());
         userAuth.setAccessToken(cryptoUtils.encrypt(responseData.path("access_token").asText()));
         userAuth.setRefreshToken(cryptoUtils.encrypt(responseData.path("refresh_token").asText()));
         userAuth.setExpiredAt(responseData.path("expires_in").asInt(3600));
         userAuth.setStatus(OAuthStatus.ACTIVE);
         userOAuthConfigRepository.save(userAuth);
         oAuthService.NextScheduler(userAuth);
         log.info("[BACKGROUND SUCCESS] Token refreshed cleanly via Quartz context thread for asset: {}", userAuth.getId());
        } 
    catch(Exception e){
        log.error("[BACKGROUND TRACK REFRESH FAILURE] Shifting record state to retry group pool framework: {}", e.getMessage());
     log.error(e.getMessage());
     userAuth.setStatus(OAuthStatus.RETRY_FAILED);
    }
    }
}

