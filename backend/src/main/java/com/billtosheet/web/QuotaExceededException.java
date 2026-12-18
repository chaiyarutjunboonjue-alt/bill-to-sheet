package com.billtosheet.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/** 429 that also carries the quota headers so the extension can update its display. */
public class QuotaExceededException extends ApiException {
    private final transient HttpHeaders headers;

    public QuotaExceededException(HttpHeaders headers, int limit) {
        super(HttpStatus.TOO_MANY_REQUESTS, "QUOTA_EXCEEDED", "Free plan limit of " + limit + " images/day reached");
        this.headers = headers;
    }

    public HttpHeaders headers() { return headers; }
}
