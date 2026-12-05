-- V28 活动名单快照、券唯一归因与画像新鲜度
-- 只新增列/索引，不修改任何既有迁移或历史数据。

-- 活动：乐观锁版本 + 发放时确认的人群快照。
ALTER TABLE campaign ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE campaign ADD COLUMN audience_snapshot TEXT;
ALTER TABLE campaign ADD COLUMN audience_fingerprint VARCHAR(64);

-- 发放记录：精确绑定本次发出的会员券。
ALTER TABLE campaign_issue ADD COLUMN member_coupon_id BIGINT;

-- 仅在“该会员在该模板下只有一张券”时回填；有多张（普通渠道 + 活动）无法唯一归因，
-- 保持 NULL，由界面明确标记为“历史未归因”，不做猜测。
UPDATE campaign_issue ci
SET member_coupon_id = (
    SELECT MIN(mc.id)
    FROM member_coupon mc
    JOIN campaign c ON c.id = ci.campaign_id
    WHERE mc.member_id = ci.member_id
      AND mc.coupon_template_id = c.coupon_template_id
    HAVING COUNT(*) = 1
)
WHERE ci.member_coupon_id IS NULL;

CREATE UNIQUE INDEX uq_campaign_issue_member_coupon
    ON campaign_issue (member_coupon_id)
    WHERE member_coupon_id IS NOT NULL;

-- 画像新鲜度：算法版本、失效标记、重算失败追踪。
ALTER TABLE member_persona ADD COLUMN algorithm_version VARCHAR(24) NOT NULL DEFAULT 'legacy';
ALTER TABLE member_persona ADD COLUMN stale BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE member_persona ADD COLUMN stale_reason VARCHAR(200);
ALTER TABLE member_persona ADD COLUMN last_refresh_attempt_at TIMESTAMP;
ALTER TABLE member_persona ADD COLUMN last_refresh_error VARCHAR(500);
