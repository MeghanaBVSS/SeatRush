package com.seatrush.payments;

import com.seatrush.common.ApiException;
import org.springframework.http.HttpStatus;

class PaymentProviderException extends ApiException {
    PaymentProviderException(Exception cause) {
        super(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER", "The payment service did not respond. You have not been charged; please retry.");
        initCause(cause);
    }
}
