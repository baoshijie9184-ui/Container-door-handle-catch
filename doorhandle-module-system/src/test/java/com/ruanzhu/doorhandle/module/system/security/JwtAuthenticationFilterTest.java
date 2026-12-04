package com.ruanzhu.doorhandle.module.system.security;

import com.ruanzhu.doorhandle.framework.security.TenantContext;
import com.ruanzhu.doorhandle.framework.security.TenantPrincipal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.module.system.util.JwtUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesFileRequestsFromHttpOnlyCookieWhenAuthorizationHeaderIsAbsent() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        when(jwtUtil.getUsernameFromToken("cookie-token")).thenReturn("alice");
        when(jwtUtil.getUserIdFromToken("cookie-token")).thenReturn(42L);
        when(jwtUtil.validateToken("cookie-token")).thenReturn(true);
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(
                new TenantPrincipal(42L, "alice", "N/A", List.of())
        );

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/files/images/batch/img.jpg");
        request.setServletPath("/api/files/images/batch/img.jpg");
        request.setCookies(new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("alice");
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                .isInstanceOf(TenantPrincipal.class)
                .extracting("userId").isEqualTo(42L);
    }

    @Test
    void authenticatesAuthCheckRequestsInsteadOfWhitelistingThem() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        when(jwtUtil.getUsernameFromToken("header-token")).thenReturn("alice");
        when(jwtUtil.getUserIdFromToken("header-token")).thenReturn(42L);
        when(jwtUtil.validateToken("header-token")).thenReturn(true);
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(
                new TenantPrincipal(42L, "alice", "N/A", List.of())
        );

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/check");
        request.setServletPath("/api/auth/check");
        request.addHeader("Authorization", "Bearer header-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("alice");
    }

    @Test
    void rejectsTokenWhenImmutableUserIdDoesNotMatchLoadedUser() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        when(jwtUtil.getUsernameFromToken("token")).thenReturn("alice");
        when(jwtUtil.getUserIdFromToken("token")).thenReturn(99L);
        when(jwtUtil.validateToken("token")).thenReturn(true);
        when(userDetailsService.loadUserByUsername("alice"))
                .thenReturn(new TenantPrincipal(42L, "alice", "N/A", List.of()));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/check");
        request.setServletPath("/api/auth/check");
        request.addHeader("Authorization", "Bearer token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void enforcesCsrfDoubleSubmitForCookieWritesWhenEnabled() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        filter.setCsrfDoubleSubmitEnabled(true);
        when(jwtUtil.getUsernameFromToken("cookie-token")).thenReturn("alice");
        when(jwtUtil.getUserIdFromToken("cookie-token")).thenReturn(42L);
        when(jwtUtil.validateToken("cookie-token")).thenReturn(true);
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(
                new TenantPrincipal(42L, "alice", "N/A", List.of())
        );

        MockHttpServletRequest missingHeader = new MockHttpServletRequest("POST", "/api/devices");
        missingHeader.setServletPath("/api/devices");
        missingHeader.setCookies(new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"));
        MockHttpServletResponse missingResp = new MockHttpServletResponse();
        filter.doFilter(missingHeader, missingResp, new MockFilterChain());
        assertThat(missingResp.getStatus()).isEqualTo(403);
        assertThat(missingResp.getContentAsString()).contains("CSRF 令牌校验失败");

        String token = AuthCookieNames.generateXsrfToken();
        MockHttpServletRequest mismatched = new MockHttpServletRequest("POST", "/api/devices");
        mismatched.setServletPath("/api/devices");
        mismatched.setCookies(
                new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"),
                new Cookie(AuthCookieNames.XSRF_COOKIE_NAME, token)
        );
        mismatched.addHeader(AuthCookieNames.XSRF_HEADER_NAME, AuthCookieNames.generateXsrfToken());
        MockHttpServletResponse mismatchResp = new MockHttpServletResponse();
        filter.doFilter(mismatched, mismatchResp, new MockFilterChain());
        assertThat(mismatchResp.getStatus()).isEqualTo(403);

        MockHttpServletRequest valid = new MockHttpServletRequest("POST", "/api/devices");
        valid.setServletPath("/api/devices");
        valid.setCookies(
                new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"),
                new Cookie(AuthCookieNames.XSRF_COOKIE_NAME, token)
        );
        valid.addHeader(AuthCookieNames.XSRF_HEADER_NAME, token);
        MockHttpServletResponse validResp = new MockHttpServletResponse();
        filter.doFilter(valid, validResp, new MockFilterChain());
        assertThat(validResp.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    void excludesLoginAndBearerRequestsFromCsrfDoubleSubmitWhileGuardingLogout() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        filter.setCsrfDoubleSubmitEnabled(true);
        when(jwtUtil.getUsernameFromToken("api-token")).thenReturn("alice");
        when(jwtUtil.getUserIdFromToken("api-token")).thenReturn(42L);
        when(jwtUtil.validateToken("api-token")).thenReturn(true);
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(
                new TenantPrincipal(42L, "alice", "N/A", List.of())
        );

        MockHttpServletRequest login = new MockHttpServletRequest("POST", "/api/auth/login");
        login.setServletPath("/api/auth/login");
        login.setCookies(new Cookie("DOOR_HANDLE_TOKEN", "stale-cookie"));
        MockHttpServletResponse loginResp = new MockHttpServletResponse();
        filter.doFilter(login, loginResp, new MockFilterChain());
        assertThat(loginResp.getStatus()).isEqualTo(200);

        MockHttpServletRequest logoutWithoutCsrf = new MockHttpServletRequest("POST", "/api/auth/logout");
        logoutWithoutCsrf.setServletPath("/api/auth/logout");
        logoutWithoutCsrf.setCookies(new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"));
        MockHttpServletResponse logoutResp = new MockHttpServletResponse();
        filter.doFilter(logoutWithoutCsrf, logoutResp, new MockFilterChain());
        assertThat(logoutResp.getStatus()).isEqualTo(403);

        MockHttpServletRequest bearerPost = new MockHttpServletRequest("POST", "/api/devices");
        bearerPost.setServletPath("/api/devices");
        bearerPost.addHeader("Authorization", "Bearer api-token");
        MockHttpServletResponse bearerResp = new MockHttpServletResponse();
        filter.doFilter(bearerPost, bearerResp, new MockFilterChain());
        assertThat(bearerResp.getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsCookieWriteEvenWhenAuthorizationBearerHeaderIsAlsoPresent() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        filter.setCsrfDoubleSubmitEnabled(true);

        MockHttpServletRequest mixed = new MockHttpServletRequest("POST", "/api/devices");
        mixed.setServletPath("/api/devices");
        mixed.setCookies(new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"));
        mixed.addHeader("Authorization", "Bearer dummy");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(mixed, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("CSRF 令牌校验失败");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void rejectsDuplicateXsrfHeadersAndDuplicateXsrfCookies() throws Exception {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        UserDetailsService userDetailsService = mock(UserDetailsService.class);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtUtil, userDetailsService, new ObjectMapper());
        filter.setCsrfDoubleSubmitEnabled(true);

        String token = AuthCookieNames.generateXsrfToken();
        MockHttpServletRequest duplicateHeader = new MockHttpServletRequest("POST", "/api/devices");
        duplicateHeader.setServletPath("/api/devices");
        duplicateHeader.setCookies(
                new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"),
                new Cookie(AuthCookieNames.XSRF_COOKIE_NAME, token)
        );
        duplicateHeader.addHeader(AuthCookieNames.XSRF_HEADER_NAME, token);
        duplicateHeader.addHeader(AuthCookieNames.XSRF_HEADER_NAME, token);
        MockHttpServletResponse dupHeaderResp = new MockHttpServletResponse();
        filter.doFilter(duplicateHeader, dupHeaderResp, new MockFilterChain());
        assertThat(dupHeaderResp.getStatus()).isEqualTo(403);

        MockHttpServletRequest duplicateCookie = new MockHttpServletRequest("POST", "/api/devices");
        duplicateCookie.setServletPath("/api/devices");
        duplicateCookie.setCookies(
                new Cookie("DOOR_HANDLE_TOKEN", "cookie-token"),
                new Cookie(AuthCookieNames.XSRF_COOKIE_NAME, null),
                new Cookie(AuthCookieNames.XSRF_COOKIE_NAME, token)
        );
        duplicateCookie.addHeader(AuthCookieNames.XSRF_HEADER_NAME, token);
        MockHttpServletResponse dupCookieResp = new MockHttpServletResponse();
        filter.doFilter(duplicateCookie, dupCookieResp, new MockFilterChain());
        assertThat(dupCookieResp.getStatus()).isEqualTo(403);
    }
}
