package com.example.workflow.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.workflow.model.OAuthStatus;
import com.example.workflow.model.UserEntity;
import com.example.workflow.model.UserOAuthConfig;

public interface UserOAuthConfigRepository  extends JpaRepository<UserOAuthConfig,UUID>{
    Optional<UserOAuthConfig> findByUserAndProviderAndStatus(UserEntity user,String provider,OAuthStatus status);
    Optional<UserOAuthConfig> findByUserAndProvider(UserEntity user,String provider);
    List<UserOAuthConfig> findByStatus(OAuthStatus status);
}
