package com.example.shop.order.client;

import com.example.shop.common.web.ApiException;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Turns a failed downstream call into the error order-service returns to its own caller.
 * Business rejections (409 Conflict) pass through. Everything else means the dependency is
 * unavailable or misbehaving, so the caller gets 503 or 502 instead of a stack trace.
 */
final class DownstreamErrors {

    private static final Logger log = LoggerFactory.getLogger(DownstreamErrors.class);

    private DownstreamErrors() {
    }

    static RuntimeException translate(String service, Throwable failure) {
        if (failure instanceof ApiException apiException) {
            return apiException;
        }
        if (failure instanceof HttpClientErrorException clientError) {
            String detail = detailOf(clientError);
            if (clientError.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
                return ApiException.conflict(detail);
            }
            log.error("{} rejected a request from order-service with {}: {}", service,
                    clientError.getStatusCode().value(), detail);
            return new ApiException(HttpStatus.BAD_GATEWAY, "Bad Gateway",
                    service + " rejected the request (" + clientError.getStatusCode().value() + ").", clientError);
        }
        if (failure instanceof CallNotPermittedException) {
            return ApiException.serviceUnavailable(service + " is unavailable (circuit open). Please retry shortly.",
                    failure);
        }
        if (failure instanceof BulkheadFullException) {
            return ApiException.serviceUnavailable("Too many concurrent requests to " + service + ". Please retry.",
                    failure);
        }
        log.warn("Call to {} failed: {}", service, failure.toString());
        return ApiException.serviceUnavailable(service + " is unavailable. Please retry shortly.", failure);
    }

    private static String detailOf(HttpClientErrorException error) {
        try {
            ProblemDetail problem = error.getResponseBodyAs(ProblemDetail.class);
            if (problem != null && problem.getDetail() != null) {
                return problem.getDetail();
            }
        } catch (RuntimeException ignored) {
            // Body was not a problem detail; fall back to the status text.
        }
        return error.getStatusText();
    }
}
