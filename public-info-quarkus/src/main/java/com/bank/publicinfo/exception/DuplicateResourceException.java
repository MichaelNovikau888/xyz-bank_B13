package com.bank.publicinfo.exception;

/** Ресурс с такими уникальными данными уже существует (HTTP 409). */
public class DuplicateResourceException extends ValidationException {
    public DuplicateResourceException(String message) { super(message); }
}
