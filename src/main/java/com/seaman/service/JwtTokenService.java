package com.seaman.service;

import com.seaman.constant.AppStatus;
import com.seaman.exception.BusinessException;
import io.jsonwebtoken.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class JwtTokenService {

    private final SecretKey jwtSecretKey;

    //retrieve username from jwt token
    public String getUsernameFromToken(String token) {
        return getClaimFromToken(token, Claims::getSubject);
    }

    public String getJti(String token) {
        return getClaimFromToken(token, Claims::getId);
    }

    //retrieve expiration date from jwt token
    public Date getExpirationDateFromToken(String token) {
        return getClaimFromToken(token, Claims::getExpiration);
    }

    public <T> T getClaimFromToken(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = getAllClaimsFromToken(token);
        return claimsResolver.apply(claims);
    }

    //for retrieving any information from token we will need the secret key
    public Claims parseClaims(String token) {
        try {
            return Jwts.parser().verifyWith(jwtSecretKey).build().parseSignedClaims(token).getPayload();
        } catch (ExpiredJwtException ex) {
            throw new BusinessException(AppStatus.JWT_EXPIRE, ex.getMessage());
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BusinessException(AppStatus.JWT_SIGNATURE_INVALID, ex.getMessage());
        }
    }

    private Claims getAllClaimsFromToken(String token) {
        return parseClaims(token);
    }

    public boolean verifyToken(String token) {
        parseClaims(token);
        return true;
    }

    //check if the token has expired
    private Boolean isTokenExpired(String token) {
        final Date expiration = getExpirationDateFromToken(token);
        return expiration.before(new Date());
    }

    //generate token for user
    public String generateToken(UserDetails userDetails) {
        Map<String, Object> claims = new HashMap<>();
        return doGenerateToken(claims, userDetails.getUsername());
    }

    public String generateToken(Map<String, Object> claims, UserDetails userDetails) {
        return doGenerateToken(claims, userDetails.getUsername());
    }

    public String generateToken(Map<String, Object> claims, String username) {
        return doGenerateToken(claims, username);
    }

    private String doGenerateToken(Map<String, Object> claims, String subject) {

        Date issuedAt = new Date();
        return Jwts.builder().claims(claims)
                .subject(subject)
                .issuedAt(issuedAt)
                .expiration(Date.from(issuedAt.toInstant().plusSeconds(30 * 60)))
                .signWith(jwtSecretKey, Jwts.SIG.HS256)
                .compact();
    }

    //validate token
    public Boolean validateToken(String token, UserDetails userDetails) {
        final String username = getUsernameFromToken(token);
        return (username.equals(userDetails.getUsername()) && !isTokenExpired(token));
    }

    public Boolean validateToken(String token, String subject) {
        final String username = getUsernameFromToken(token);
        return (username.equals(subject) && !isTokenExpired(token));
    }

    public Boolean validateToken(String token) {
        return !isTokenExpired(token);
    }

}
