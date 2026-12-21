package com.danyeoolgae.storage;

public class EtagMismatchException extends RuntimeException {
    public EtagMismatchException(String message) { super(message); }
}
