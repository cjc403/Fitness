-- Retain complete invalid DEMO measurement records before excluding them from live trends.
-- No data is moved by this migration. Movement requires the explicit demo-repair runner.
-- No foreign key to a live measurement: the snapshot must survive its removal/restoration.
CREATE TABLE demo_measurement_quarantine (
    original_measurement_id BIGINT PRIMARY KEY,
    venue_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    original_json TEXT NOT NULL,
    reason VARCHAR(300) NOT NULL,
    quarantined_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_demo_measurement_quarantine_venue ON demo_measurement_quarantine(venue_id);
