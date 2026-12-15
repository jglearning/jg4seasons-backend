-- 개인 코드 암호문(ADR 0054): 재발급 없이 반 카드를 다시 인쇄하려고 AES-256-GCM 암호문을 함께 저장한다. 로그인 확인은 identifier(HMAC) 그대로.
-- code_cipher = nonce 12바이트 + 암호문 + 태그 16바이트(개인 코드 4자리면 32바이트), AAD = personal_code:<user_id>.
-- code_key_version = 암호화 키 버전(설정 jg4seasons.auth.personal-code-keys). 둘은 늘 함께 있거나 함께 없다(CHECK).
-- 칸 추가만 한다. 기존 개인 코드 행은 둘 다 NULL로 남고, 앱 일회성 실행기(fill)가 채운다 — 키가 앱에만 있어 Flyway로는 채울 수 없다.
ALTER TABLE auth_identity
    ADD COLUMN code_cipher      VARBINARY(64)    NULL COMMENT 'personal_code: AES-256-GCM(nonce + 암호문 + 태그)',
    ADD COLUMN code_key_version TINYINT UNSIGNED NULL COMMENT 'code_cipher의 키 버전',
    ADD CONSTRAINT ck_auth_identity_code_cipher_pair CHECK ((code_cipher IS NULL) = (code_key_version IS NULL));
