-- One-time bootstrap. 1) Dashboard > Authentication > Add user: email "<username>@<SYNTHETIC_EMAIL_DOMAIN>", strong password, auto-confirm.
-- 2) Replace the two placeholders and run in the SQL editor:
insert into public.profiles (id, username, display_name, role, status)
select id, '<username>', '<Display Name>', 'creator', 'active'
from auth.users where email = '<username>@<domain>';
