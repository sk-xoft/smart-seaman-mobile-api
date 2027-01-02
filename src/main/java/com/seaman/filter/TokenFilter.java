package com.seaman.filter;

import com.google.gson.Gson;
import com.seaman.constant.AppSys;
import com.seaman.exception.CommonException;
import com.seaman.model.response.ExceptionResponse;
import com.seaman.service.JwtTokenService;
import com.seaman.service.MessageCodeService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.GenericFilterBean;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.ObjectUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;

@RequiredArgsConstructor
public class TokenFilter extends GenericFilterBean {

    private final Logger log = LoggerFactory.getLogger(this.getClass());

    private final JwtTokenService jwtTokenService;

    private final MessageCodeService messageCodeService;

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain) throws IOException, ServletException, CommonException {

        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        String authorization = request.getHeader("Authorization");
        if (ObjectUtils.isEmpty(authorization) || !authorization.startsWith("Bearer ")) {
            filterChain.doFilter(servletRequest, servletResponse);
            return;
        }

        Claims claims;
        try {
            claims = jwtTokenService.parseClaims(authorization.substring(7));
        } catch (CommonException ex) {
            SecurityContextHolder.clearContext();
            String code = ex.getCode();
            String lang = request.getHeader(AppSys.HEADER_ACCEPT_LANGUAGE);
            String message = messageCodeService.getMessageDescription(code, lang);
            ExceptionResponse exceptionResponse = new ExceptionResponse();
            exceptionResponse.setCode(code);
            exceptionResponse.setDescription(message);
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            log.warn("JWT authentication failed: {}", code);
            response.getWriter().write(new Gson().toJson(exceptionResponse));
            return;
        }

        String username = claims.getSubject();
        if (username != null) {
            request.setAttribute(AppSys.JWT_SUBJECT, username);
            request.setAttribute(AppSys.JWT_JTI, claims.getId());
            List<GrantedAuthority> authorities = new ArrayList<>();
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(username, "(protected)", authorities);
            SecurityContext context = SecurityContextHolder.getContext();
            context.setAuthentication(authentication);
        }

        // Controller and downstream filter errors retain their own HTTP status and error contract.
        filterChain.doFilter(servletRequest, servletResponse);
    }
}
