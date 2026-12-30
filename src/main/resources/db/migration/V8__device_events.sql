-- Event Log: every on/off change of a hardware signal (annunciation alarms,
-- breakers, PT Fail, relays, AVR mode, communication...), detected by the
-- Modbus gateway service on its 1s poll and stored with the exact time it
-- happened - unlike the 60s reading snapshots, a change that comes and goes
-- between two snapshots is still recorded here.
create table device_events (
    id bigserial primary key,
    device_id varchar(64) not null references devices(id) on delete cascade,
    occurred_at timestamptz not null,
    signal varchar(50) not null,
    label varchar(100) not null,
    state varchar(30) not null
);
create index idx_device_events_time on device_events(occurred_at desc);
create index idx_device_events_device_time on device_events(device_id, occurred_at desc);

-- New "Event Log" permission menu, granted to Super Admin only - same
-- pattern as V3 (Data Log) and V7 (Trend).
insert into permissions (role_id, menu, function, can_read, can_write)
select r.id, 'Event Log', 'manage', true, true
from roles r
where r.name = 'Super Admin'
on conflict (role_id, menu, function) do nothing;
