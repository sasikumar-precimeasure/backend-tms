-- New "Trend" permission menu (charts of stored readings over a start/end
-- range). Granted to the Super Admin role only - any other role must have
-- it explicitly granted via Roles > Edit, same pattern as V3's "Data Log".
-- "on conflict" so it doesn't fail where the row was already granted by hand
-- via Roles > Edit before this migration ran.
insert into permissions (role_id, menu, function, can_read, can_write)
select r.id, 'Trend', 'manage', true, true
from roles r
where r.name = 'Super Admin'
on conflict (role_id, menu, function) do nothing;
