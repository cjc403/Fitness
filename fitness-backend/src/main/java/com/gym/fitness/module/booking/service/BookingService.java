package com.gym.fitness.module.booking.service;

import com.gym.fitness.common.constant.ErrorCode;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.common.util.SecurityUtil;
import com.gym.fitness.module.booking.dto.BookingRequest;
import com.gym.fitness.module.booking.dto.BookingResponse;
import com.gym.fitness.module.booking.dto.BookingWorkbench;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.booking.repository.BookingRepository;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.course.repository.CourseScheduleRepository;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.member.entity.MemberEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class BookingService {
    private final BookingRepository bookingRepository;
    private final CourseScheduleRepository scheduleRepository;
    private final MemberRepository memberRepository;
    private final com.gym.fitness.module.training.service.TrainingService training;
    private final com.gym.fitness.common.util.VenueMutationLock venueLock;
    private final com.gym.fitness.module.finance.service.EntitlementValueService values;
    private final com.gym.fitness.module.notice.service.NotificationService notifications;
    private final com.gym.fitness.module.commercial.service.CrossVenueService crossVenue;
    private final com.gym.fitness.module.persona.service.PersonaService personaService;

    @Transactional(readOnly = true)
    private String courseName(CourseScheduleEntity schedule) {
        return schedule == null || schedule.getCourse() == null ? "课程" : schedule.getCourse().getName();
    }

    private Long venueIdOf(BookingEntity booking) {
        return booking.getSchedule() == null ? null : booking.getSchedule().getVenueId();
    }

    @Transactional(readOnly = true)
    public List<BookingEntity> list() {
        if (SecurityUtil.hasRole("COACH")) return bookingRepository.findBySchedule_VenueIdAndSchedule_CoachIdOrderByBookedAtDesc(requireCurrentVenueId(), SecurityUtil.getCurrentUserId());
        return SecurityUtil.isSuperAdmin()
                ? bookingRepository.findAllByOrderByBookedAtDesc()
                : bookingRepository.findBySchedule_VenueIdOrderByBookedAtDesc(requireCurrentVenueId());
    }

    @Transactional(readOnly = true)
    public BookingWorkbench workbench(String keyword, String status, int page, int size) {
        Long venueId = SecurityUtil.isSuperAdmin() ? null : requireCurrentVenueId();
        Long coachId = SecurityUtil.hasRole("COACH") ? SecurityUtil.getCurrentUserId() : null;
        String filter = status == null ? "" : status.trim().toUpperCase(java.util.Locale.ROOT);
        if (!filter.isEmpty() && !java.util.Set.of("BOOKED", "WAITLISTED", "ATTENDED", "LEAVE", "NO_SHOW", "CANCELLED").contains(filter)) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "预约状态无效");
        }
        String query = keyword == null ? "" : keyword.trim().toLowerCase(java.util.Locale.ROOT);
        if (query.length() > 100) throw new BusinessException(ErrorCode.PARAM_ERROR, "搜索内容不能超过 100 字");
        String pattern = query.isEmpty() ? "" : "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        int current = Math.max(1, page), limit = Math.max(1, Math.min(100, size));
        var result = bookingRepository.workbench(venueId, coachId, filter, pattern,
                org.springframework.data.domain.PageRequest.of(current - 1, limit,
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "bookedAt", "id")));
        var counts = new java.util.HashMap<String, Long>();
        long total = 0;
        for (Object[] row : bookingRepository.countWorkbenchStatuses(venueId, coachId)) {
            long count = ((Number) row[1]).longValue();
            counts.put(String.valueOf(row[0]), count);
            total += count;
        }
        var summary = new BookingWorkbench.Summary(counts.getOrDefault("BOOKED", 0L), counts.getOrDefault("WAITLISTED", 0L),
                counts.getOrDefault("ATTENDED", 0L), counts.getOrDefault("LEAVE", 0L), counts.getOrDefault("NO_SHOW", 0L),
                counts.getOrDefault("CANCELLED", 0L), total);
        return new BookingWorkbench(result.getContent().stream().map(BookingResponse::from).toList(),
                result.getTotalElements(), current, limit, summary);
    }

    @Transactional(readOnly = true)
    public List<BookingEntity> overdueList() {
        return bookingRepository.findOverdue(SecurityUtil.isSuperAdmin() ? null : requireCurrentVenueId(),
                SecurityUtil.hasRole("COACH") ? SecurityUtil.getCurrentUserId() : null, LocalDateTime.now());
    }

    @Transactional
    public BookingEntity create(BookingRequest request) {
        MemberEntity member = values.lockMemberServices(request.getMemberId());
        if (!"ACTIVE".equals(member.getStatus()) || Boolean.TRUE.equals(member.getBlacklistFlag()))
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "该会员当前不可预约");
        venueLock.acquire(member.getVenueId());
        values.assertBookableMember(member.getId());
        CourseScheduleEntity schedule = scheduleRepository.findByIdForUpdate(request.getScheduleId())
                .orElseThrow(() -> new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND));
        if (SecurityUtil.hasRole("MEMBER")) {
            if (!java.util.Objects.equals(member.getUserId(), SecurityUtil.getCurrentUserId()))
                throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        } else {
            assertAccessibleVenue(member.getVenueId());
            assertAccessibleVenue(schedule.getVenueId());
        }
        // 跨店通用：会员所属门店，或持有覆盖该排课门店的有效权益，都可以预约
        if (!member.getVenueId().equals(schedule.getVenueId())
                && !crossVenue.memberCanAccessVenue(member.getId(), member.getVenueId(), schedule.getVenueId())) {
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "会员与排课必须属于同一场馆");
        }
        if (!"SCHEDULED".equals(schedule.getStatus()) || schedule.getScheduledStartTime().isBefore(LocalDateTime.now()))
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
        var existing = bookingRepository.findByScheduleIdAndMemberId(schedule.getId(), member.getId());
        if (existing.isPresent() && !"CANCELLED".equals(existing.get().getStatus()))
            throw new BusinessException(ErrorCode.BOOKING_ALREADY_EXISTS);
        long enrolled = Optional.ofNullable(schedule.getEnrolledCount()).orElse(0);
        if (enrolled >= schedule.getMaxStudents()) throw new BusinessException(ErrorCode.SCHEDULE_FULL);
        BookingEntity entity = existing.orElseGet(BookingEntity::new);
        entity.setScheduleId(schedule.getId());
        entity.setMemberId(member.getId());
        entity.setStatus("BOOKED");
        entity.setBookedAt(LocalDateTime.now());
        entity.setCancelledAt(null);
        entity.setCancelReason(null);
        schedule.setEnrolledCount((int) enrolled + 1);
        scheduleRepository.save(schedule);
        BookingEntity saved = bookingRepository.saveAndFlush(entity);
        training.reserve(saved, schedule, request.getEntitlementId());
        personaService.markStale(member.getId(), "创建预约");
        return saved;
    }

    @Transactional
    public BookingEntity cancel(Long id, String reason) {
        BookingEntity entity = find(id);
        if (entity.getSchedule().getScheduledStartTime().isBefore(LocalDateTime.now().plusHours(2))) {
            if (!SecurityUtil.isSuperAdmin() && !SecurityUtil.hasRole("MANAGER"))
                throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "临时取消请由店长办理");
            if (reason == null || reason.isBlank()) throw new BusinessException(ErrorCode.PARAM_ERROR, "临时取消必须填写原因");
        }
        return cancelEntity(entity, reason);
    }

    @Transactional
    public BookingEntity createForCurrentMember(Long scheduleId) {
        return createForCurrentMember(scheduleId, null);
    }

    @Transactional
    public BookingEntity createForCurrentMember(Long scheduleId, Long entitlementId) {
        MemberEntity member = currentMember();
        BookingRequest request = new BookingRequest();
        request.setMemberId(member.getId());
        request.setScheduleId(scheduleId);
        request.setEntitlementId(entitlementId);
        return create(request);
    }

    @Transactional
    public BookingEntity cancelForCurrentMember(Long id) {
        MemberEntity member = currentMember();
        BookingEntity entity = find(id);
        if (!member.getId().equals(entity.getMemberId())) throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        if (!"BOOKED".equals(entity.getStatus()) && !"WAITLISTED".equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "只有已预约或候补中的记录可以取消");
        }
        if (entity.getSchedule().getScheduledStartTime().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BusinessException(ErrorCode.BOOKING_CANCEL_TOO_LATE, "开课前 2 小时内不能自助取消，请联系前台");
        }
        return cancelEntity(entity, "会员自助取消");
    }

    @Transactional
    public BookingEntity joinWaitlistForCurrentMember(Long scheduleId) {
        MemberEntity member = values.lockMemberServices(currentMember().getId());
        venueLock.acquire(member.getVenueId());
        values.assertBookableMember(member.getId());
        CourseScheduleEntity schedule = scheduleRepository.findByIdForUpdate(scheduleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND));
        boolean venueOk = member.getVenueId().equals(schedule.getVenueId())
                || crossVenue.memberCanAccessVenue(member.getId(), member.getVenueId(), schedule.getVenueId());
        if (!venueOk || !"SCHEDULED".equals(schedule.getStatus())
                || schedule.getScheduledStartTime().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_BOOKABLE);
        }
        var existing = bookingRepository.findByScheduleIdAndMemberId(scheduleId, member.getId());
        if (existing.isPresent() && !"CANCELLED".equals(existing.get().getStatus())) {
            throw new BusinessException(ErrorCode.BOOKING_ALREADY_EXISTS);
        }
        long enrolled = Optional.ofNullable(schedule.getEnrolledCount()).orElse(0);
        if (enrolled < schedule.getMaxStudents()) return createForCurrentMember(scheduleId);
        BookingEntity booking = existing.orElseGet(BookingEntity::new);
        booking.setScheduleId(scheduleId);
        booking.setMemberId(member.getId());
        booking.setStatus("WAITLISTED");
        booking.setBookedAt(LocalDateTime.now());
        booking.setWaitlistPosition((int) bookingRepository.countByScheduleIdAndStatus(scheduleId, "WAITLISTED") + 1);
        booking.setCancelledAt(null);
        booking.setCancelReason(null);
        BookingEntity saved = bookingRepository.save(booking);
        personaService.markStale(member.getId(), "加入候补");
        return saved;
    }

    @Transactional
    public BookingEntity requestLeaveForCurrentMember(Long id, String reason) {
        MemberEntity member = currentMember();
        BookingEntity entity = find(id);
        if (!member.getId().equals(entity.getMemberId())) throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        if (!"BOOKED".equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "只有待参加预约可以请假");
        }
        if (entity.getSchedule().getScheduledStartTime().isBefore(LocalDateTime.now().plusHours(2))) {
            throw new BusinessException(ErrorCode.BOOKING_CANCEL_TOO_LATE, "开课前 2 小时内不能自助请假");
        }
        entity.setStatus("LEAVE");
        entity.setLeaveRequestedAt(LocalDateTime.now());
        entity.setCancelReason(reason == null || reason.isBlank() ? "会员请假" : reason);
        training.release(id, entity.getCancelReason());
        CourseScheduleEntity schedule = entity.getSchedule();
        schedule.setEnrolledCount(Math.max(0, schedule.getEnrolledCount() - 1));
        scheduleRepository.save(schedule);
        BookingEntity saved = bookingRepository.save(entity);
        promoteWaitlist(schedule);
        return saved;
    }

    private BookingEntity cancelEntity(BookingEntity entity, String reason) {
        if ("CANCELLED".equals(entity.getStatus())) return entity;
        if (!List.of("BOOKED", "WAITLISTED").contains(entity.getStatus()))
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "已签到、已请假或爽约的记录不能直接取消");
        training.release(entity.getId(), reason == null || reason.isBlank() ? "取消预约" : reason);
        notifications.notifyMember(entity.getMemberId(), venueIdOf(entity), "BOOKING",
                "预约已取消",
                "《" + courseName(entity.getSchedule()) + "》的预约已取消，原因：" + (reason == null || reason.isBlank() ? "未填写" : reason),
                "BOOKING", entity.getId());
        String oldStatus = entity.getStatus();
        entity.setStatus("CANCELLED");
        entity.setCancelledAt(LocalDateTime.now());
        entity.setCancelReason(reason == null || reason.isBlank() ? "后台取消" : reason);
        CourseScheduleEntity schedule = entity.getSchedule();
        if ("BOOKED".equals(oldStatus)) {
            schedule.setEnrolledCount(Math.max(0, schedule.getEnrolledCount() - 1));
            scheduleRepository.save(schedule);
        }
        BookingEntity saved = bookingRepository.save(entity);
        if ("BOOKED".equals(oldStatus)) promoteWaitlist(schedule);
        personaService.markStale(entity.getMemberId(), "取消预约");
        return saved;
    }

    @Transactional
    public BookingEntity checkIn(Long id) {
        BookingEntity entity = find(id);
        if (SecurityUtil.hasRole("COACH")
                && !SecurityUtil.getCurrentUserId().equals(entity.getSchedule().getCoachId())) {
            throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        }
        if (!"BOOKED".equals(entity.getStatus()))
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "只有已预约记录可以签到");
        entity.setStatus("ATTENDED");
        entity.setCheckedInAt(LocalDateTime.now());
        BookingEntity saved = bookingRepository.save(entity);
        // 到店行为变化后画像必须失效，下一次读取按统一规则重算。
        personaService.markStale(entity.getMemberId(), "课程签到");
        return saved;
    }

    @Transactional
    public BookingEntity markNoShow(Long id) {
        BookingEntity entity = find(id);
        if (SecurityUtil.hasRole("COACH")
                && !SecurityUtil.getCurrentUserId().equals(entity.getSchedule().getCoachId())) {
            throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        }
        if (!"BOOKED".equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "只有待参加预约可以标记爽约");
        }
        if (entity.getSchedule().getScheduledStartTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "课程开始前不能标记爽约");
        }
        entity.setStatus("NO_SHOW");
        notifications.notifyMember(entity.getMemberId(), entity.getSchedule().getVenueId(), "BOOKING",
                "课程未到店，已记录爽约",
                "《" + courseName(entity.getSchedule()) + "》未签到，已记录爽约；课包预占已释放、未扣次数。",
                "BOOKING", entity.getId());
        training.release(id, "爽约记录，释放预占，不自动扣课");
        personaService.markStale(entity.getMemberId(), "爽约记录");
        entity.setNoShowPenaltyPoints(Math.max(1, entity.getNoShowPenaltyPoints() == null ? 1 : entity.getNoShowPenaltyPoints() + 1));
        return bookingRepository.save(entity);
    }

    private void promoteWaitlist(CourseScheduleEntity schedule) {
        if (!"SCHEDULED".equals(schedule.getStatus()) || schedule.getScheduledStartTime().isBefore(LocalDateTime.now())) return;
        while (schedule.getEnrolledCount() < schedule.getMaxStudents()) {
            var candidate=bookingRepository.findFirstByScheduleIdAndStatusOrderByWaitlistPositionAscBookedAtAsc(schedule.getId(), "WAITLISTED");
            if(candidate.isEmpty())return;
            var next=candidate.get();
            var member=memberRepository.findById(next.getMemberId()).orElseThrow();
            if(!"ACTIVE".equals(member.getStatus())||Boolean.TRUE.equals(member.getBlacklistFlag())||!crossVenue.memberCanAccessVenue(member.getId(),member.getVenueId(),schedule.getVenueId())||!training.tryReserveWaitlist(next,schedule)) {
                next.setStatus("CANCELLED");next.setCancelledAt(LocalDateTime.now());next.setCancelReason("候补失效：会员状态或私教课包不可用，请联系前台");next.setWaitlistPosition(null);bookingRepository.saveAndFlush(next);
                personaService.markStale(next.getMemberId(), "候补失效取消");
                continue;
            }
                    next.setStatus("BOOKED");
                    next.setWaitlistPosition(null);
                    bookingRepository.save(next);
                    personaService.markStale(next.getMemberId(), "候补转正");
                    schedule.setEnrolledCount(schedule.getEnrolledCount() + 1);
                    scheduleRepository.save(schedule);
                    // 候补转正必须通知会员：否则他不知道已补上位，没来就会被记爽约
                    notifications.notifyMember(next.getMemberId(), schedule.getVenueId(), "BOOKING",
                            "候补已转为正式预约",
                            "《" + courseName(schedule) + "》有人取消，你已从候补自动转为正式预约，请按时到店（开课前 2 小时内不可自助取消）。",
                            "BOOKING", next.getId());
        }
    }

    private BookingEntity find(Long id) {
        Long venueId=bookingRepository.findVenueId(id).orElseThrow(() -> new BusinessException(ErrorCode.BOOKING_NOT_FOUND));
        if (SecurityUtil.hasRole("MEMBER")) {
            bookingRepository.findByIdAndMemberId(id, currentMember().getId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.BOOKING_NOT_FOUND));
        } else assertAccessibleVenue(venueId);
        venueLock.acquire(venueId);
        Long scheduleId = bookingRepository.findScheduleId(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.BOOKING_NOT_FOUND));
        scheduleRepository.findByIdForUpdate(scheduleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND));
        BookingEntity booking = bookingRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.BOOKING_NOT_FOUND));
        if (!SecurityUtil.hasRole("MEMBER")) assertAccessibleVenue(booking.getSchedule().getVenueId());
        return booking;
    }

    private void assertAccessibleVenue(Long venueId) {
        if (!SecurityUtil.isSuperAdmin() && !venueId.equals(requireCurrentVenueId())) {
            throw new BusinessException(ErrorCode.BOOKING_NOT_FOUND);
        }
    }

    private Long requireCurrentVenueId() {
        Long venueId = SecurityUtil.getCurrentOrganizationId();
        if (venueId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return venueId;
    }

    private MemberEntity currentMember() {
        Long userId = SecurityUtil.getCurrentUserId();
        if (userId == null) throw new BusinessException(ErrorCode.UNAUTHORIZED);
        return memberRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND, "当前账号尚未绑定会员档案"));
    }
}
