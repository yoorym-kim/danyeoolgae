package com.danyeoolgae.infra.ai;

/** AI에게서 쓸 수 있는 답을 받지 못했다. */
public class AiException extends RuntimeException {
    public AiException(String message, Throwable cause) { super(message, cause); }
}
