package com.tomato.dispatch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RiderOfferItem(
        @JsonProperty("offer_id") String offerId,
        @JsonProperty("order_id") String orderId
) {
}
