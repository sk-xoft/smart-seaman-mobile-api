package com.seaman.interceptor;

import com.seaman.constant.AppSys;
import com.seaman.exception.BusinessException;
import com.seaman.utils.HttpsUtils;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class APIInterceptorTest {

    private final APIInterceptor interceptor = new APIInterceptor(new HttpsUtils());

    @Test
    void activationGetDoesNotRequireMobileHeaders() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/activate-user");
        request.setServletPath("/v1/activate-user");

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), null));
        assertNotNull(request.getAttribute(AppSys.TRACE_ID));
        assertEquals(AppSys.LANG_EN, request.getAttribute(AppSys.LANGUAGE));
    }

    @Test
    void otherRequestsStillRequireMobileHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/profile");
        request.setServletPath("/v1/profile");

        assertThrows(BusinessException.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), null));
    }
}
