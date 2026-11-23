package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Path;

public interface AttachmentValidation {
    enum Outcome { VALID, REJECTED, UNAVAILABLE }
    record Result(Outcome outcome,String mediaType) {
        public Result {
            if(outcome==null || (outcome==Outcome.VALID && !allowed(mediaType))
                    || (outcome!=Outcome.VALID && mediaType!=null)) throw new IllegalArgumentException("Invalid validation result");
        }
        public static Result unavailable() { return new Result(Outcome.UNAVAILABLE,null); }
        public static Result rejected() { return new Result(Outcome.REJECTED,null); }
    }
    Result validate(Path file,String declaredMediaType,long expectedBytes);
    static boolean allowed(String mediaType) {
        return "image/png".equals(mediaType) || "image/jpeg".equals(mediaType) || "application/pdf".equals(mediaType);
    }
}
