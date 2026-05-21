package com.example.workflow.model;


import jakarta.persistence.Column;
import jakarta.persistence.Entity;

import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name="oauth_provider_config")
public class OAuthProviderConfig extends BaseEntity {
    
    @Column(name="provider",nullable=false,unique=true)
    public String provider;
    @Column(name="clientid",nullable=false)
    public String clientId;
    @Column(name="clientsecret",nullable=false)
    public String clientSecret;

    @Column(name="redirecturl",nullable=false,length=500)
    public String redirectUrl;
    @Column(name="tokenurl",nullable = false,length=500)
    public String tokenUrl;
  
}
