package com.airlinetracker.flightdata.config;

import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.flightdata.controller.FlightController;
import com.airlinetracker.flightdata.service.FlightDataService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(FlightController.class)
@Import({EdgeSecurityConfig.class, EdgeSecurityAndRateLimitTest.CacheConfig.class})
@TestPropertySource(properties = "edge.rate-limit.enabled=false")
class EdgeSecurityAndRateLimitTest {

    @TestConfiguration
    static class CacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("flight-candidates", "flight-candidates-stale", "weather-metar", "nas-status");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private FlightDataService flightDataService;

    @Test
    void allowsGuestFlightRoutesAndBlocksAuthAndArbitraryRoutes() throws Exception {
        when(flightDataService.getFlightsByIdent("UAL123")).thenReturn(List.of(
                FlightData.builder().faFlightId("UAL123-1").ident("UAL123").status("Scheduled").build()));

        mockMvc.perform(get("/api/v1/flight/UAL123/candidates")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/flight/UAL123/instance/UAL123-1")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/flight/UAL123/instance/UAL123-1/summary/retry")).andExpect(status().isAccepted());

        mockMvc.perform(get("/api/v1/auth/login")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/flight/UAL123/arbitrary")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/flight/UAL123/arbitrary/future")).andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/prometheus").header("X-Forwarded-For", "203.0.113.10"))
                .andExpect(status().isForbidden());
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWith503WhenRedisIsUnavailable() throws Exception {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new IllegalStateException("Redis connection refused"));

        EdgeRateLimitFilter filter = new EdgeRateLimitFilter(provider, 100, 5, 1);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/flight/UAL123/candidates");
        request.addHeader("X-Real-IP", "203.0.113.42");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsRequestsWith429WhenTokenBucketIsEmpty() throws Exception {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(0L);

        EdgeRateLimitFilter filter = new EdgeRateLimitFilter(provider, 100, 5, 1);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/flight/UAL123/summary/id1");
        request.setRemoteAddr("198.51.100.7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(429);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void permitsRequestsAndPrefersProxyRealIpHeader() throws Exception {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(provider.getIfAvailable()).thenReturn(redis);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(1L);

        EdgeRateLimitFilter filter = new EdgeRateLimitFilter(provider, 100, 5, 1);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/flight/UAL123/candidates");
        request.addHeader("X-Real-IP", "10.0.0.8");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(chain).doFilter(request, response);
        verify(redis).execute(any(RedisScript.class),
                org.mockito.ArgumentMatchers.eq(List.of("edge:ratelimit:flight:10.0.0.8")),
                org.mockito.ArgumentMatchers.eq("100"),
                org.mockito.ArgumentMatchers.eq("1"),
                any());
    }
}
