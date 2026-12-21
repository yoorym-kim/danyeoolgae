package com.danyeoolgae.infra.storage;

public class EtagMismatchException extends RuntimeException {
    public EtagMismatchException(String message) { super(message); }
}
