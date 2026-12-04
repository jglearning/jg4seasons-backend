# 운영 사용량 exporter. 설정과 RDS CA 묶음을 이미지에 넣고 태그(커밋 SHA)로 되돌린다. DB 접속 정보는 실행할 때 환경 변수
# SQLEXPORTER_TARGET_DSN으로만 받는다(Parameter Store /jg4seasons/monitoring/USAGE_DB_DSN).
# DSN 모양: mysql://jg4s_usage:<비밀번호>@<RDS 엔드포인트 이름>:3306/jg4seasons?tls=custom&tls-ca=/etc/rds-ca.pem
#   호스트는 IP가 아니라 엔드포인트 이름이어야 한다(인증서의 이름을 확인한다).
# 베이스 0.25.0(2026-12-03). digest는 여러 아키텍처(amd64·arm64)를 포함한다. 셸이 없고 nobody로 실행한다.
FROM burningalchemist/sql_exporter:0.25.0@sha256:1f97b7fb15e139eeb4e0d2d32b015dce0957e9d4a70868e1646b92051c1054ff

# rds-ca.pem: RDS 서울 리전 묶음(truststore.pki.rds.amazonaws.com/ap-northeast-2/ap-northeast-2-bundle.pem, 2026-12-04 받음,
# SHA-256 913fb5b814f17af79d4c1622584a8d0ceddf5b0d76fe353d0c7d1186cdd6b229). 루트 CA 3개(RSA2048 G1·RSA4096 G1·ECC384 G1).
# 비밀값이 아니다. 실행하는 사용자가 바꿀 수 없게 root 소유의 읽기 전용으로 넣는다.
# 새 폴더에 넣지 않는다: --chmod=0444가 만든 폴더에도 적용돼 nobody가 들어가지 못한다(셸이 없어 mkdir도 못 함). /etc는 베이스에 있다
COPY --chmod=0444 sql_exporter.yml /etc/sql_exporter.yml
COPY --chmod=0444 rds-ca.pem /etc/rds-ca.pem

USER 65534:65534
ENTRYPOINT ["/bin/sql_exporter", "-config.file=/etc/sql_exporter.yml"]
