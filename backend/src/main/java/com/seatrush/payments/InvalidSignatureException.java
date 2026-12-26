package com.seatrush.payments;

import com.seatrush.common.ApiException;
import org.springframework.http.HttpStatus;

class InvalidSignatureException extends ApiException {
    InvalidSignatureException() {
        super(HttpStatus.BAD_REQUEST, "BAD_SIGNATURE", "Webhook signature is not valid");
    }
}
