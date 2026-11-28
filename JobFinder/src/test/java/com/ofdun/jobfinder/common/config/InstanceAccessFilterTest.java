package com.ofdun.jobfinder.common.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InstanceAccessFilterTest {
    @Test
    void readerRejectsRestWritesAndGraphqlPost() throws Exception {
        for (String method : new String[] {"POST", "PUT", "PATCH", "DELETE"}) {
            var request = new MockHttpServletRequest(method, "/api/v2");
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            new InstanceAccessFilter("reader", true).doFilter(request, response, chain);
            assertEquals(503, response.getStatus());
            assertEquals("reader", response.getHeader("X-JobFinder-Instance"));
            assertNull(chain.getRequest());
            assertEquals("no-store", response.getHeader("Cache-Control"));
        }
    }

    @Test
    void readerAllowsSafeRequests() throws Exception {
        for (String method : new String[] {"GET", "HEAD", "OPTIONS"}) {
            var request = new MockHttpServletRequest(method, "/api/v2/categories");
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            new InstanceAccessFilter("reader", true).doFilter(request, response, chain);
            assertNotNull(chain.getRequest());
        }
    }

    @Test
    void writerAllowsMutation() throws Exception {
        var chain = new MockFilterChain();
        new InstanceAccessFilter("primary", false)
                .doFilter(
                        new MockHttpServletRequest("POST", "/api/v2/applicants"),
                        new MockHttpServletResponse(),
                        chain);
        assertNotNull(chain.getRequest());
    }
}
