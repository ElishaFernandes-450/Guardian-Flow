-- Guardian approval of new phones (migration 0010). Runs after 01-04 in the same database (re-uses schema t).
\set ON_ERROR_STOP on
set client_min_messages = notice;

do $$
declare
  pa uuid := 'abababab-0000-0000-0000-00000000000a';  pb uuid := 'abababab-0000-0000-0000-00000000000b';
  e1 uuid := 'abababab-0000-0000-0000-0000000000e1';  e2 uuid := 'abababab-0000-0000-0000-0000000000e2';
  e3 uuid := 'abababab-0000-0000-0000-0000000000e3';  e4 uuid := 'abababab-0000-0000-0000-0000000000e4';
  fa uuid; fb uuid; kid uuid; code text; r jsonb; dev uuid; pin text; wrong text; h text;
begin
  insert into auth.users (id, email, email_confirmed_at, raw_user_meta_data) values
    (pa, 'g-pa@example.com', now(), '{"display_name":"Gwen"}'), (pb, 'g-pb@example.com', now(), '{"display_name":"Hal"}');
  insert into auth.users (id, is_anonymous) select x, true from unnest(array[e1,e2,e3,e4]) x;
  select family_id into fa from public.family_members where user_id = pa;
  select family_id into fb from public.family_members where user_id = pb;
  update public.subscriptions set plan_id = 'family' where family_id = fa;
  perform t.login(pa); insert into public.children (family_id, name) values (fa, 'GKid') returning id into kid; perform t.logout();

  -- ===== A. the phone asks; nothing is stored in the clear; the family is told
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e1);
  r := public.redeem_pairing_code(code, 'Sibling phone', 'android', 'Pixel', '15', '1.0');
  perform t.ok((r ->> 'ok')::boolean and (r ->> 'awaiting_guardian_approval')::boolean, 'A1 redeem reports that a parent must approve');
  perform t.ok(r ->> 'pin' ~ '^[0-9]{6}$', 'A2 the PIN is 6 digits');
  pin := r ->> 'pin'; dev := (r ->> 'device_id')::uuid;
  perform t.fails('select * from public.device_pairing_secrets', 'A3 a phone cannot read the PIN-hash table', '%permission denied%');
  perform t.logout();
  perform t.ok((select pairing_pin from public.devices where id = dev) is null, 'A4 devices.pairing_pin is empty');
  select pin_hash into h from public.device_pairing_secrets where device_id = dev;
  perform t.ok(h is not null and h <> pin and h !~ pin, 'A5 only a hash of the PIN is stored');
  perform t.ok(exists (select 1 from public.notifications where device_id = dev and type = 'pairing_requested'), 'A6 the family is notified of the request');

  -- ===== B. the phone cannot join by itself
  perform t.login(e1);
  r := public.confirm_device_pairing();
  perform t.ok(r ->> 'error' = 'awaiting_guardian_approval', 'B1 confirm before approval is refused');
  perform t.fails(format('select public.approve_device_pairing(%L, %L)', dev, pin), 'B2 the phone itself cannot approve (even with the right PIN)', '%forbidden%');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.family_members where user_id = e1), 'B3 no family membership was created');
  perform t.ok((select status from public.devices where id = dev) = 'pending', 'B4 the device is still pending');

  -- ===== C. who may approve
  perform t.login(pb);
  perform t.fails(format('select public.approve_device_pairing(%L, %L)', dev, pin), 'C1 a parent of another family cannot approve', '%forbidden%');
  perform t.logout();
  perform t.login_anon_role();
  perform t.fails(format('select public.approve_device_pairing(%L, %L)', dev, pin), 'C2 a signed-out visitor cannot approve', '%permission denied%');
  perform t.logout();

  -- ===== D. wrong PIN is counted, right PIN approves
  wrong := case when pin = '000000' then '000001' else '000000' end;
  perform t.login(pa);
  r := public.approve_device_pairing(dev, wrong);
  perform t.ok(r ->> 'error' = 'wrong_pin' and (r ->> 'attempts_left')::int = 4, 'D1 a wrong PIN is refused and counted');
  perform t.ok((select approved_at from public.devices where id = dev) is null, 'D2 still not approved');
  r := public.approve_device_pairing(dev, pin);
  perform t.ok((r ->> 'ok')::boolean, 'D3 the right PIN approves');
  perform t.ok((select approved_by from public.devices where id = dev) = pa, 'D4 the approving parent is recorded');
  r := public.approve_device_pairing(dev, pin);
  perform t.ok((r ->> 'already_approved')::boolean, 'D6 approving twice does nothing new');
  perform t.logout();
  perform t.ok(not exists (select 1 from public.device_pairing_secrets where device_id = dev), 'D5 the PIN hash is deleted after approval');
  perform t.ok(exists (select 1 from public.audit_log where entity_id = dev::text and action = 'device.pairing_approved'), 'D7 the approval is in the audit log');

  -- ===== E. after approval the phone can confirm
  perform t.login(e1);
  r := public.confirm_device_pairing();
  perform t.ok((r ->> 'ok')::boolean, 'E1 confirm works after approval');
  perform t.logout();
  perform t.ok((select status from public.devices where id = dev) = 'active', 'E2 the device is active');

  -- ===== F. five wrong PINs cancel the request, even if the right PIN follows
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e2); r := public.redeem_pairing_code(code, 'Phone 2', 'android'); pin := r ->> 'pin'; dev := (r ->> 'device_id')::uuid; perform t.logout();
  wrong := case when pin = '111111' then '222222' else '111111' end;
  perform t.login(pa);
  for i in 1..4 loop r := public.approve_device_pairing(dev, wrong); end loop;
  perform t.ok(r ->> 'error' = 'wrong_pin' and (r ->> 'attempts_left')::int = 1, 'F1 four wrong PINs leave one try');
  r := public.approve_device_pairing(dev, wrong);
  perform t.ok(r ->> 'error' = 'too_many_attempts', 'F2 the fifth wrong PIN locks the request');
  r := public.approve_device_pairing(dev, pin);
  perform t.ok(not (r ->> 'ok')::boolean, 'F3 the right PIN no longer works after a lock');
  perform t.logout();
  perform t.login(e2); r := public.confirm_device_pairing(); perform t.logout();
  perform t.ok(not (r ->> 'ok')::boolean, 'F4 the locked phone cannot join');

  -- ===== G. the approver must still be a parent when the phone confirms
  perform t.login(pa); select pairing_code into code from public.create_pairing_code(kid); perform t.logout();
  perform t.login(e3); r := public.redeem_pairing_code(code, 'Phone 3', 'android'); pin := r ->> 'pin'; dev := (r ->> 'device_id')::uuid; perform t.logout();
  update public.devices set approved_at = now(), approved_by = pb where id = dev;   -- approved by someone who is NOT a parent of this family
  perform t.login(e3); r := public.confirm_device_pairing(); perform t.logout();
  perform t.ok(r ->> 'error' = 'approver_no_longer_valid', 'G1 an approval from someone who is not a parent of the family is refused at joining time');
  perform t.ok(not exists (select 1 from public.family_members where user_id = e3), 'G2 and no membership is created');

  -- ===== H. expired requests cannot be approved
  update public.devices set pending_expires_at = now() - interval '1 minute' where id = dev;
  perform t.login(pa); r := public.approve_device_pairing(dev, pin); perform t.logout();
  perform t.ok(r ->> 'error' = 'request_expired_or_handled', 'H1 an expired request cannot be approved');

  raise notice 'PASS: guardian approval suite complete';
end $$;
