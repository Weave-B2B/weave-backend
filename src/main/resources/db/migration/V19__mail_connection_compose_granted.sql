-- 기존 Gmail 연결은 읽기 전용 권한으로 보수적으로 처리한다.
ALTER TABLE public.mail_connection ADD COLUMN compose_granted boolean NOT NULL DEFAULT false;
