-- V29: retain pre-upgrade coupon candidates without treating them as proven attribution.
-- V28 inferred member_coupon_id from member + template uniqueness. A unique coupon
-- may have come from an ordinary channel before the campaign. Existing rows have no
-- persisted source proof that distinguishes that guess from a later exact issuance.
-- Therefore quarantine ALL existing non-NULL links, including possibly correct ones.
-- This intentionally reduces historical exact-attribution metrics; it does not alter
-- coupons, orders, issue membership, or issue timestamps. Never infer source from time.
ALTER TABLE campaign_issue ADD COLUMN legacy_member_coupon_id BIGINT;

UPDATE campaign_issue
SET legacy_member_coupon_id = member_coupon_id,
    member_coupon_id = NULL
WHERE member_coupon_id IS NOT NULL;

-- Keep uq_campaign_issue_member_coupon: new issuances after this one-time migration
-- still write their actual member_coupon_id and remain unique. Legacy candidates
-- are audit evidence only and must never be a fallback for exact attribution.
