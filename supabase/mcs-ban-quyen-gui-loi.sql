-- Mủ Cao Su Pro v3.3.8+ — BẢN QUYỀN AN TOÀN (kiểm tra mã gia hạn TRÊN MÁY CHỦ) + GỬI LỖI CHO NHÀ PHÁT TRIỂN.
-- Chạy 1 lần: Supabase → project của app Mủ Cao Su → SQL Editor → New query → dán TOÀN BỘ → Run. Chạy lại nhiều lần không sao.
--
-- ⚠️ File trên GitHub KHÔNG chứa khoá bí mật (repo công khai): dùng bản ĐẦY ĐỦ người quản trị nhận riêng
--    (mcs-ban-quyen-gui-loi-DAY-DU.sql — có 2 giá trị thật ở mục 2). Chạy bản trên GitHub thì app báo "chưa cài khoá".
--
-- Thay đổi:
--  · App (khoá anon) KHÔNG còn đọc / ghi thẳng bảng device_trials → không ai tự sửa được hạn dùng, không xem được máy người khác.
--  · App chỉ gọi 2 hàm: mcs_lic_sync (lấy hạn dùng theo giờ MÁY CHỦ) và mcs_lic_redeem (nhập mã gia hạn 6 số / mật khẩu 16 số).
--  · Khoá bí mật MG1 + tiền tố mật khẩu gia hạn chỉ nằm trên máy chủ (bảng mcs_lic_secret — không ai đọc được), không còn trong app.
--  · Nhập sai 5 lần trong 30 phút (tính theo máy VÀ theo mã thiết bị) → khoá nhập mã 30 phút (bảng mcs_lic_fail).
--  · Mã 6 số đã dùng ở BẤT KỲ máy nào cùng mã thiết bị thì không dùng lại được.
--  · Trang quản lý / app Quản Trị (đăng nhập email quản trị) vẫn xem / Thêm ngày / đặt lại mật khẩu như cũ (ghi thẳng device_trials).
--  · Bảng mcs_bug_reports + mcs_customer_names cho mục "🐞 Gửi lỗi cho nhà phát triển".

-- ========== 1. Bảng hạn sử dụng device_trials (giữ nguyên dữ liệu cũ, chỉ thêm cột) ==========
create table if not exists public.device_trials (
  fingerprint           text primary key,
  license_expiry        bigint,
  admin_override_expiry bigint,
  admin_override_at     text,
  pw_reset_at           text,
  updated_at            timestamptz default now()
);
alter table public.device_trials add column if not exists device_code text;
alter table public.device_trials add column if not exists used_codes  jsonb not null default '[]'::jsonb;
alter table public.device_trials add column if not exists last_seen   bigint;
alter table public.device_trials add column if not exists device_name text;
alter table public.device_trials add column if not exists app_version text;
alter table public.device_trials add column if not exists created_at  timestamptz default now();
alter table public.device_trials enable row level security;
do $$ declare p record; begin            -- bỏ MỌI quy tắc cũ (trước đây cho app đọc / ghi thẳng)
  for p in select policyname from pg_policies where schemaname = 'public' and tablename = 'device_trials' loop
    execute format('drop policy %I on public.device_trials', p.policyname);
  end loop;
end $$;
create policy mcs_dt_admin on public.device_trials for all to authenticated
  using ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com') with check ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com');
revoke all on public.device_trials from anon;
create index if not exists device_trials_dc on public.device_trials (device_code);

-- ========== 2. Khoá bí mật (chỉ hàm trên máy chủ đọc được) ==========
create table if not exists public.mcs_lic_secret (k text primary key, v text not null);
alter table public.mcs_lic_secret enable row level security;
revoke all on public.mcs_lic_secret from anon, authenticated;
insert into public.mcs_lic_secret (k, v) values ('mg1', '__KHOA_MG1__'), ('pw', '__TIEN_TO_MAT_KHAU__')
  on conflict (k) do update set v = excluded.v where excluded.v not like '\_\_%';

-- ========== 3. Nhật ký nhập sai (chống dò mã) ==========
create table if not exists public.mcs_lic_fail (
  id          bigserial primary key,
  fingerprint text,
  device_code text,
  at          timestamptz not null default now()
);
create index if not exists mcs_lic_fail_fp on public.mcs_lic_fail (fingerprint, at desc);
create index if not exists mcs_lic_fail_dc on public.mcs_lic_fail (device_code, at desc);
alter table public.mcs_lic_fail enable row level security;
revoke all on public.mcs_lic_fail from anon, authenticated;

-- ========== 4. Hàm nội bộ (app KHÔNG gọi được) ==========
-- băm giống hệt hashStr của app / công cụ quản trị (số nguyên 32 bit như JavaScript, lấy trị tuyệt đối)
create or replace function public.mcs_mg1_hash(s text) returns bigint language plpgsql immutable as $$
declare h bigint := 0; i int;
begin
  for i in 1 .. coalesce(length(s), 0) loop
    h := h * 31 + ascii(substr(s, i, 1));
    h := ((h + 2147483648) % 4294967296 + 4294967296) % 4294967296 - 2147483648;
  end loop;
  return abs(h);
end $$;

-- mã gia hạn 6 số → số ngày (1..999); sai → -1
create or replace function public.mcs_mg1_decode(dc text, code text) returns int language plpgsql stable security definer
set search_path = public as $$
declare sec text; chk int; enc int; ks bigint; d int;
begin
  if code is null or code !~ '^\d{6}$' or dc is null then return -1; end if;
  select v into sec from public.mcs_lic_secret where k = 'mg1';
  if sec is null or sec like '\_\_%' then return -1; end if;
  chk := substr(code, 1, 3)::int; enc := substr(code, 4, 3)::int;
  ks := public.mcs_mg1_hash(dc || '|' || sec) % 1000;
  d := (((enc - ks) % 1000) + 1000) % 1000;
  if d < 1 or public.mcs_mg1_hash(dc || '|' || lpad(d::text, 3, '0') || '|' || sec || '|chk') % 1000 <> chk then return -1; end if;
  return d;
end $$;

-- 0 giờ (giờ Việt Nam) của 1 mốc mili giây; null = hôm nay
create or replace function public.mcs_lic_day(ms bigint default null) returns bigint language sql stable as $$
  select (extract(epoch from (date_trunc('day', coalesce(to_timestamp(ms / 1000.0), now()) at time zone 'Asia/Ho_Chi_Minh')
          at time zone 'Asia/Ho_Chi_Minh')) * 1000)::bigint
$$;

-- giá trị số bất kể kiểu cột cũ (bigint / numeric / text)
create or replace function public.mcs_num(v anyelement) returns bigint language sql immutable as $$
  select case when v is null then null when v::text ~ '^-?\d+(\.\d+)?$' then round(v::text::numeric)::bigint else null end
$$;

revoke execute on function public.mcs_mg1_hash(text) from public, anon, authenticated;
revoke execute on function public.mcs_mg1_decode(text, text) from public, anon, authenticated;
revoke execute on function public.mcs_lic_day(bigint) from public, anon, authenticated;

-- ========== 5. Hàm app gọi ==========
-- Đồng bộ: trả {license_expiry, today, device_code, admin_override_at, pw_reset_at, used}. App KHÔNG đặt được hạn dùng.
-- Máy mới: hạn = hôm nay (KHÔNG có ngày dùng thử miễn phí — giống app trước đây). p_legacy = vân tay cũ (còn số phiên bản
-- trình duyệt) → máy chưa có dòng theo vân tay mới thì chép dòng cũ sang.
drop function if exists public.mcs_lic_sync(text, text, text, text);
create or replace function public.mcs_lic_sync(p_fp text, p_dc text, p_name text, p_ver text, p_legacy text default null) returns json
language plpgsql security definer set search_path = public as $$
declare r public.device_trials; today bigint := public.mcs_lic_day();
begin
  if p_fp is null or p_fp !~ '^fp_[0-9a-z]{1,40}$' or p_dc is null or p_dc !~ '^\d{4}$' then
    return json_build_object('error', 'input');
  end if;
  select * into r from public.device_trials where fingerprint = p_fp for update;
  if not found and p_legacy is not null and p_legacy <> p_fp and p_legacy ~ '^fp_[0-9a-z]{1,40}$' then
    insert into public.device_trials (fingerprint, license_expiry, admin_override_expiry, admin_override_at, pw_reset_at,
                                      device_code, used_codes, updated_at)
      select p_fp, license_expiry, admin_override_expiry, admin_override_at, pw_reset_at, device_code, used_codes, now()
      from public.device_trials where fingerprint = p_legacy
      on conflict (fingerprint) do nothing;
    select * into r from public.device_trials where fingerprint = p_fp for update;
  end if;
  if not found then
    insert into public.device_trials (fingerprint, device_code, license_expiry, used_codes, last_seen, device_name, app_version, updated_at)
      values (p_fp, p_dc, today, '[]'::jsonb, today, left(p_name, 120), left(p_ver, 20), now())
      returning * into r;
  else
    update public.device_trials
      set last_seen = greatest(coalesce(last_seen, 0), today), device_name = left(p_name, 120), app_version = left(p_ver, 20),
          device_code = coalesce(device_code, p_dc), license_expiry = coalesce(public.mcs_num(license_expiry), today),
          updated_at = now()
      where fingerprint = p_fp returning * into r;
  end if;
  return json_build_object('license_expiry', public.mcs_num(r.license_expiry), 'today', today, 'device_code', r.device_code,
    'admin_override_at', r.admin_override_at::text, 'admin_override_expiry', public.mcs_num(r.admin_override_expiry),
    'pw_reset_at', r.pw_reset_at::text, 'used', jsonb_array_length(coalesce(r.used_codes, '[]'::jsonb)));
end $$;

-- Nhập mã: 6 số (mã gia hạn MG1, dùng 1 lần) hoặc 16 số (mật khẩu gia hạn hôm nay + p_days thêm / bớt).
-- Trả {ok, days, license_expiry} hoặc {error: bad(left)|used|locked(until)|days|past|norow|format|nokey}
create or replace function public.mcs_lic_redeem(p_fp text, p_code text, p_days int default null) returns json
language plpgsql security definer set search_path = public as $$
declare r public.device_trials; today bigint := public.mcs_lic_day(); nfail int; last_at timestamptz; cur bigint;
        d int; ne bigint; pw text; vn timestamp := now() at time zone 'Asia/Ho_Chi_Minh';
begin
  select * into r from public.device_trials where fingerprint = p_fp for update;
  if not found or r.device_code is null then return json_build_object('error', 'norow'); end if;
  if not exists (select 1 from public.mcs_lic_secret where k = 'mg1' and v not like '\_\_%') then
    return json_build_object('error', 'nokey');
  end if;
  cur := coalesce(public.mcs_num(r.license_expiry), today);
  delete from public.mcs_lic_fail where at < now() - interval '1 day';
  select count(*), max(at) into nfail, last_at from public.mcs_lic_fail
    where at > now() - interval '30 minutes' and (fingerprint = p_fp or device_code = r.device_code);
  if nfail >= 5 then
    return json_build_object('error', 'locked', 'until', (extract(epoch from last_at + interval '30 minutes') * 1000)::bigint);
  end if;
  p_code := regexp_replace(coalesce(p_code, ''), '\s', '', 'g');
  if p_code ~ '^\d{6}$' then
    d := public.mcs_mg1_decode(r.device_code, p_code);
    if d < 0 then
      insert into public.mcs_lic_fail (fingerprint, device_code) values (p_fp, r.device_code);
      return json_build_object('error', 'bad', 'left', 4 - nfail);
    end if;
    if exists (select 1 from public.device_trials where device_code = r.device_code and used_codes ? p_code) then
      return json_build_object('error', 'used');
    end if;
    ne := greatest(public.mcs_lic_day(cur), today) + d * 86400000::bigint;
    update public.device_trials set license_expiry = ne, used_codes = coalesce(used_codes, '[]'::jsonb) || to_jsonb(p_code),
      updated_at = now() where fingerprint = p_fp;
    return json_build_object('ok', true, 'days', d, 'license_expiry', ne);
  elsif p_code ~ '^\d{16}$' then
    select v into pw from public.mcs_lic_secret where k = 'pw';
    -- chấp nhận ngày hôm nay ± 1 (máy khách lệch múi giờ / qua nửa đêm)
    if pw is null or p_code not in (pw || r.device_code || to_char(vn, 'MMDD'), pw || r.device_code || to_char(vn - interval '1 day', 'MMDD'),
                      pw || r.device_code || to_char(vn + interval '1 day', 'MMDD')) then
      insert into public.mcs_lic_fail (fingerprint, device_code) values (p_fp, r.device_code);
      return json_build_object('error', 'bad', 'left', 4 - nfail);
    end if;
    if p_days is null or p_days = 0 or abs(p_days) > 999 then return json_build_object('error', 'days'); end if;
    ne := public.mcs_lic_day(greatest(cur, today)) + p_days * 86400000::bigint;
    if p_days < 0 then ne := public.mcs_lic_day(cur) + p_days * 86400000::bigint; end if;
    if ne < today then return json_build_object('error', 'past'); end if;
    update public.device_trials set license_expiry = ne, updated_at = now() where fingerprint = p_fp;
    return json_build_object('ok', true, 'days', p_days, 'license_expiry', ne);
  else
    return json_build_object('error', 'format');
  end if;
end $$;

revoke execute on function public.mcs_lic_sync(text, text, text, text, text) from public;
revoke execute on function public.mcs_lic_redeem(text, text, int) from public;
grant execute on function public.mcs_lic_sync(text, text, text, text, text) to anon, authenticated;
grant execute on function public.mcs_lic_redeem(text, text, int) to anon, authenticated;

-- ========== 6. GỬI LỖI CHO NHÀ PHÁT TRIỂN + TÊN KHÁCH HÀNG (tiền tố mcs_) ==========
create table if not exists public.mcs_bug_reports (
  id bigserial primary key, fingerprint text not null, device_code text, device_name text, app_version text,
  note text, report text not null, seen boolean not null default false, created_at timestamptz default now());
create index if not exists mcs_bug_reports_fp on public.mcs_bug_reports (fingerprint, created_at desc);
alter table public.mcs_bug_reports enable row level security;
drop policy if exists mcs_br_insert on public.mcs_bug_reports;
drop policy if exists mcs_br_admin on public.mcs_bug_reports;
create policy mcs_br_insert on public.mcs_bug_reports for insert to anon, authenticated
  with check (length(report) < 300000 and coalesce(length(note), 0) < 2000 and seen = false);
create policy mcs_br_admin on public.mcs_bug_reports for all to authenticated
  using ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com') with check ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com');
create table if not exists public.mcs_customer_names (fingerprint text primary key, customer_name text, updated_at timestamptz default now());
alter table public.mcs_customer_names enable row level security;
drop policy if exists mcs_cn_admin on public.mcs_customer_names;
create policy mcs_cn_admin on public.mcs_customer_names for all to authenticated
  using ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com') with check ((auth.jwt() ->> 'email') = 'nguyentai219@gmail.com');
