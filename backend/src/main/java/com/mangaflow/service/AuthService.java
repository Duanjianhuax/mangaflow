package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.config.AppProperties;
import com.mangaflow.config.CreditProperties;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.SysUser;
import com.mangaflow.mapper.SysUserMapper;
import com.mangaflow.security.JwtUtil;
import com.mangaflow.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final AppProperties props;
    private final CreditService creditService;
    private final CreditProperties creditProps;

    public Dtos.LoginResp login(Dtos.LoginReq req) {
        SysUser user = userMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, req.username()));
        if (user == null || !passwordEncoder.matches(req.password(), user.getPassword())) {
            // 不区分「用户不存在」和「密码错误」，避免账号枚举
            throw new BizException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        LoginUser loginUser = new LoginUser(user.getId(), user.getUsername(), user.getNickname(),
                user.getRole(), user.getWorkspaceId());
        String token = jwtUtil.generate(loginUser);
        return new Dtos.LoginResp(token, props.getJwt().getExpireMinutes() * 60, toVO(user));
    }

    public Dtos.UserVO register(Dtos.RegisterReq req) {
        Long exists = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, req.username()));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.PARAM_ERROR, "用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(req.username());
        user.setPassword(passwordEncoder.encode(req.password()));
        user.setNickname(req.nickname() == null ? req.username() : req.nickname());
        user.setRole("PRODUCER");
        user.setWorkspaceId(1L);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        // 注册赠初始积分（GRANT +1000）；biz_no 用该用户唯一标识，重复注册已被前置校验挡住
        creditService.grant(user.getId(), creditProps.getGrantOnRegister(), "REG-" + user.getId(), "注册赠送");
        return toVO(user);
    }

    public Dtos.UserVO toVO(SysUser user) {
        return new Dtos.UserVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                user.getWorkspaceId());
    }

    public Dtos.UserVO me(LoginUser user) {
        return new Dtos.UserVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(),
                user.getWorkspaceId());
    }
}
