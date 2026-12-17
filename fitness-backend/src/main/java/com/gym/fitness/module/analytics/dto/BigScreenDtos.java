package com.gym.fitness.module.analytics.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 数据大屏：一次性聚合出屏幕需要的全部数字，避免前端轮询十几个接口。
 *
 * <p>所有数字都从业务表实时算出来，不做缓存、不写死；门店隔离沿用经营分析的口径
 * （超管可看全部门店或指定门店，店长只能看本店）。</p>
 */
public final class BigScreenDtos {
    private BigScreenDtos() {
    }

    public record BigScreenView(
            String venueName,
            Long venueId,
            List<VenueOption> venueOptions,
            LocalDateTime generatedAt,
            Kpi kpi,
            List<StageCount> stages,
            GenderSplit gender,
            List<AgeBucket> ageBuckets,
            List<MonthlyRevenue> revenueTrend,
            List<DailyVisits> visitTrend,
            List<CourseHeat> courseRanking,
            List<CoachBoard> coachRanking,
            List<ChannelCount> channels,
            List<CampaignBoard> campaigns,
            List<LiveEvent> liveFeed,
            List<VenueCompare> venueCompare
    ) {
    }

    public record Kpi(long totalMembers,
                      long activeMembers,
                      long newThisMonth,
                      long todayVisits,
                      long todayBookings,
                      long todaySchedules,
                      BigDecimal todayRevenue,
                      BigDecimal monthRevenue,
                      BigDecimal totalRevenue,
                      double attendanceRate,
                      long privateLessonsThisMonth,
                      long totalBookings,
                      int avgScore,
                      long highValueMembers) {
    }

    public record StageCount(String stage, String label, long count) {
    }

    public record GenderSplit(long male, long female, long other) {
    }

    public record AgeBucket(String label, long count) {
    }

    public record MonthlyRevenue(String month, BigDecimal revenue) {
    }

    public record DailyVisits(String date, long visits, long bookings) {
    }

    public record CourseHeat(String name, long bookings, double fillRate) {
    }

    public record CoachBoard(String name, long scheduleCount, long privateLessons, double rating) {
    }

    public record ChannelCount(String source, String label, long count) {
    }

    public record CampaignBoard(String name, String status, String statusLabel, long audience, long issued) {
    }

    public record LiveEvent(String time, String type, String text) {
    }

    public record VenueCompare(String name, long members, BigDecimal revenue) {
    }

    /** 大屏右上角的门店切换用（仅超管返回全部门店，店长空列表）。 */
    public record VenueOption(Long id, String name) {
    }
}
