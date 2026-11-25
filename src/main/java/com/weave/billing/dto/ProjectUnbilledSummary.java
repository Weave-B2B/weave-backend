package com.weave.billing.dto;

import java.math.BigDecimal;

/** BillingFacade가 제공하는 통화별 미청구 금액. 청구 가능(billable) 후보만 합산한다. */
public record ProjectUnbilledSummary(
        String currency,
        BigDecimal amount,
        long billableCount
) {
}
