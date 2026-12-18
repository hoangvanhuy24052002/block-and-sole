package com.blockandsole.rewards;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.rewards.RewardsApi.ActivityView;
import com.blockandsole.rewards.RewardsApi.HistoryPage;
import com.blockandsole.rewards.RewardsApi.LevelView;
import com.blockandsole.rewards.RewardsApi.ProgramView;
import com.blockandsole.rewards.RewardsApi.RewardsView;
import com.blockandsole.rewards.RewardsApi.SummaryView;
import com.blockandsole.rewards.RewardsService.Level;
import com.blockandsole.rewards.RewardsService.Program;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds the rewards responses from {@link RewardsService}. */
@Service
class RewardsViews {

    private final RewardsService rewards;
    private final JdbcClient jdbc;
    private final AuditService audit;

    RewardsViews(RewardsService rewards, JdbcClient jdbc, AuditService audit) {
        this.rewards = rewards;
        this.jdbc = jdbc;
        this.audit = audit;
    }


    /** Elite Collector early release access, in minutes (D84). */
    private int earlyReleaseMinutes() {
        return jdbc.sql("SELECT value FROM setting WHERE setting_key = 'rewards.elite-early-release-minutes'")
                .query(String.class).optional().map(v -> {
                    try {
                        return Math.max(0, Integer.parseInt(v.trim()));
                    } catch (NumberFormatException e) {
                        return 0;
                    }
                }).orElse(0);
    }

    @Transactional(readOnly = true)
    public ProgramView program() {
        Program p = rewards.program();
        List<LevelView> levels = Arrays.stream(Level.values())
                .map(l -> new LevelView(l.name(), l.label(), p.spend().get(l), p.rate().get(l), l.freeStandard(), l.freeExpress()))
                .toList();
        return new ProgramView(levels, p.redeemPoints(), p.redeemValue(), p.maxPercent(), p.signupBonus(), p.birthdayBonus(),
                p.reviewBonus(), p.reviewMonthlyLimit(), p.expiryMonths(), earlyReleaseMinutes());
    }

    @Transactional(readOnly = true)
    public RewardsView rewards(long userId, int pageSize) {
        if (!rewards.takesPart(userId)) {
            throw ApiException.notFound("Rewards");
        }
        return new RewardsView(summary(userId), history(userId, 1, pageSize));
    }

    /** As {@link #rewards}, for a customer account; anything else (staff, unknown id) is a 404. */
    @Transactional(readOnly = true)
    public RewardsView forStaff(long customerId, int pageSize) {
        if (!rewards.takesPart(customerId)) {
            throw ApiException.notFound("Customer");
        }
        return new RewardsView(summary(customerId), history(customerId, 1, pageSize));
    }

    @Transactional(readOnly = true)
    public HistoryPage history(long userId, int page, int pageSize) {
        List<ActivityView> items = rewards.history(userId, page, pageSize).stream().map(ActivityView::of).toList();
        return new HistoryPage(items, page, pageSize, rewards.historyCount(userId));
    }

    @Transactional
    public RewardsView adjust(long customerId, int points, String reason, long staffId) {
        if (!rewards.takesPart(customerId)) {
            throw ApiException.notFound("Customer");
        }
        if (reason.contains("<") || reason.contains(">")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the reason.", List.of(
                    new com.blockandsole.shared.error.Problems.FieldErrorDto("reason", "INVALID", "Don't use < or > here.")));
        }
        int before = rewards.balance(customerId);
        rewards.adjust(customerId, points, reason, staffId);
        audit.record(staffId, new Change("rewards.adjust", "customer", customerId,
                (points > 0 ? "Added " : "Removed ") + Math.abs(points) + " point(s): " + reason,
                Map.of("balance", before), Map.of("balance", before + points)));
        return forStaff(customerId, 10);
    }

    private SummaryView summary(long userId) {
        Program p = rewards.program();
        BigDecimal spend = rewards.spendOf(userId);
        Level level = p.levelFor(spend);
        Level next = level.ordinal() + 1 < Level.values().length ? Level.values()[level.ordinal() + 1] : null;
        int balance = rewards.balance(userId);
        boolean birthday = jdbc.sql("SELECT EXISTS (SELECT 1 FROM customer_profile WHERE user_id = :u AND birth_date IS NOT NULL)")
                .param("u", userId).query(Boolean.class).single();
        return new SummaryView(level.name(), balance, p.value(balance), spend, next == null ? null : next.name(),
                next == null ? null : p.spend().get(next).subtract(spend).max(BigDecimal.ZERO).setScale(2),
                p.rate().get(level), rewards.expiresAt(userId), birthday);
    }
}
