package com.example.workflow.model;

import java.util.Map;

public class OAuthMap {
    public static final Map<String,String>map=Map.of(
     "NOTION", "https://api.notion.com/v1/oauth/token",
        "SLACK", "https://slack.com/api/oauth.v2.access",
        "GOOGLE", "https://oauth2.googleapis.com/token",
        "GITHUB", "https://github.com/login/oauth/access_token"
    );
}
