package com.gym.fitness.module.booking.dto;

import java.util.List;

/** A bounded table page and totals for the caller's complete permitted scope. */
public record BookingWorkbench(List<BookingResponse> records, long total, int page, int size, Summary summary) {
    public record Summary(long booked, long waitlisted, long attended, long leave, long noShow,
                          long cancelled, long total) {}
}
