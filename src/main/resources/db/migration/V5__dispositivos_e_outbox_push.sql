-- BE-032: o despacho depende da notificação interna e da sessão que cadastrou o dispositivo.
CREATE TABLE push_devices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id uuid NOT NULL REFERENCES auth_sessions ON DELETE CASCADE,
    expo_token varchar(255) UNIQUE
        CHECK (expo_token ~ '^ExponentPushToken\[[A-Za-z0-9_-]+\]$'),
    platform text NOT NULL CHECK (platform IN ('android', 'ios'))
);
CREATE INDEX push_devices_session_idx ON push_devices (session_id);

CREATE TABLE push_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id uuid NOT NULL REFERENCES notifications ON DELETE CASCADE,
    device_id uuid NOT NULL REFERENCES push_devices ON DELETE CASCADE,
    session_id uuid NOT NULL REFERENCES auth_sessions ON DELETE CASCADE,
    state text NOT NULL DEFAULT 'pending'
        CHECK (state IN ('pending', 'accepted', 'handed_off', 'failed', 'cancelled')),
    available_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    claim_id uuid,
    send_attempts integer NOT NULL DEFAULT 0 CHECK (send_attempts >= 0),
    receipt_attempts integer NOT NULL DEFAULT 0 CHECK (receipt_attempts >= 0),
    ticket_id varchar(255),
    UNIQUE (notification_id, device_id),
    CHECK (state <> 'accepted' OR ticket_id IS NOT NULL)
);
CREATE INDEX push_outbox_available_idx ON push_outbox (available_at, id)
    WHERE state IN ('pending', 'accepted');
CREATE INDEX push_outbox_device_idx ON push_outbox (device_id);
CREATE INDEX push_outbox_session_idx ON push_outbox (session_id);

CREATE FUNCTION queue_notification_push() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO push_outbox (notification_id, device_id, session_id)
    SELECT NEW.id, d.id, s.id
      FROM auth_sessions s
      JOIN push_devices d ON d.session_id = s.id
     WHERE s.user_id = NEW.user_id AND d.expo_token IS NOT NULL
       AND s.revoked_at IS NULL AND s.expires_at > statement_timestamp()
    ON CONFLICT (notification_id, device_id) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER notifications_queue_push
AFTER INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION queue_notification_push();

CREATE FUNCTION unlink_session_push_devices() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE push_devices SET expo_token = NULL WHERE session_id = NEW.id AND expo_token IS NOT NULL;
    RETURN NEW;
END;
$$;

CREATE TRIGGER auth_sessions_unlink_push_devices
AFTER UPDATE OF revoked_at ON auth_sessions FOR EACH ROW
WHEN (OLD.revoked_at IS NULL AND NEW.revoked_at IS NOT NULL)
EXECUTE FUNCTION unlink_session_push_devices();
