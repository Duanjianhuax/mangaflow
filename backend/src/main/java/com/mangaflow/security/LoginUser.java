package com.mangaflow.security;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** 放进 SecurityContext 与 JWT 载荷的登录身份。 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class LoginUser implements Serializable {

    private Long id;
    private String username;
    private String nickname;
    /** ADMIN / PRODUCER / BUYER */
    private String role;
    private Long workspaceId;
}
