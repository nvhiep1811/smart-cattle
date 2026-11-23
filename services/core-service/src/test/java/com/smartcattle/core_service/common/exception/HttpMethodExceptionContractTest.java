package com.smartcattle.core_service.common.exception;

import com.smartcattle.core_service.common.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HttpMethodExceptionContractTest {
    @RestController
    static class PostOnly {
        @PostMapping("/method-fixture") ApiResponse<String> write() {
            return ApiResponse.success("Fixture accepted", "unchanged");
        }
    }

    @Test void unsupportedVerbIsAClientErrorWithAllowHeaderAndUnifiedEnvelope() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PostOnly())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/method-fixture"))
                .andExpect(status().isMethodNotAllowed()).andExpect(header().string("Allow", containsString("POST")))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test void allowedVerbRetainsItsOriginalResponse() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PostOnly())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post("/method-fixture")).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.data").value("unchanged"));
    }
}
