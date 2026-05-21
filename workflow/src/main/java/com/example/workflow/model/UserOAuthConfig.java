package com.example.workflow.model;


import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;


@Entity
@Getter
@Setter
@Table(name="user_oauth_config",
    uniqueConstraints={@UniqueConstraint(columnNames={"user_id","provider"})}
)
public class UserOAuthConfig  extends BaseEntity{
    @JoinColumn(name="user_id",nullable=false)
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    public UserEntity user;
    @Column(name="provider",nullable=false)
    public String provider;
    @Column(name="accesstoken",nullable=false,length=1000)
    public String accessToken;
    @Column(name="refreshtoken",nullable=false,length=1000)
    public String refreshToken;
    @Column(name="expiredAt",nullable=false)
    public int expiredAt;
    @Enumerated(EnumType.STRING)
      @Column(name="status",nullable=false,length=20)
    public OAuthStatus status;



}
