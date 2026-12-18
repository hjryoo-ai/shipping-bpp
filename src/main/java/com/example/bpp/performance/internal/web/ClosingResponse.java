package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.CloseStatus;
import com.example.bpp.performance.internal.domain.ClosingView;
import com.example.bpp.shared.Period;
import java.time.Instant;

/** Contract schema {@code Closing}. */
record ClosingResponse(Period period, CloseStatus status, Long planVersionId, String closedBy, Instant closedAt) {

    static ClosingResponse of(ClosingView view) {
        return new ClosingResponse(view.period(), view.status(), view.planVersionId(), view.closedBy(), view.closedAt());
    }
}
