package com.smartcattle.core_service.config;

import com.smartcattle.core_service.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MultipartUploadErrorTest {
    @RestController static class Fixture {
        @GetMapping("/upload-limit") public void fail() { throw new MaxUploadSizeExceededException(1048576); }
    }
    @Test void uploadTooLargeReturnsSafeClientErrorInsteadOfInternalServerError() throws Exception {
        MockMvcBuilders.standaloneSetup(new Fixture()).setControllerAdvice(new GlobalExceptionHandler()).build()
            .perform(get("/upload-limit"))
            .andExpect(status().is(413)).andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"))
            .andExpect(jsonPath("$.success").value(false));
    }
}
