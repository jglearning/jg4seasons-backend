-- 로컬 전용: 사용량 exporter의 조회 전용 계정(#107). 운영 계정은 운영 절차(infra/usage-exporter.md)로 따로 만든다.
-- 먼저 앱을 한 번 실행해 V18(사용량 뷰)까지 적용한다. 로컬 root 비밀번호는 무작위라 쓰지 않고, MySQL을 한 번 이 파일로 띄운다
-- (--init-file은 시작할 때 관리자 권한으로 실행한다). 저장소 최상위 폴더, Git Bash에서:
--   docker compose stop mysql
--   MSYS_NO_PATHCONV=1 docker run -d --name jg4s-usage-account -v jg4seasons-backend_mysql-data:/var/lib/mysql \
--     -v "$(pwd -W)/infra/monitoring/sql-exporter/local-account.sql:/init.sql:ro" mysql:8.4 --init-file=/init.sql
--   (30초쯤 뒤) docker rm -f jg4s-usage-account && docker compose up -d mysql
-- 다시 실행해도 같은 결과다. 비밀번호 usage-local-only는 앱 계정의 local-only처럼 이 PC 안에서만 쓰는 공개 값이다.
-- 운영과 같은 제한: 뷰 2개 SELECT만, TLS 필수, 동시 접속 2
DROP USER IF EXISTS 'jg4s_usage'@'%';
CREATE USER 'jg4s_usage'@'%' IDENTIFIED BY 'usage-local-only' REQUIRE SSL WITH MAX_USER_CONNECTIONS 2;
GRANT SELECT ON jg4seasons.usage_today TO 'jg4s_usage'@'%';
GRANT SELECT ON jg4seasons.usage_daily_latest TO 'jg4s_usage'@'%';
