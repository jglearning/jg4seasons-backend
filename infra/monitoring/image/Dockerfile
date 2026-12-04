# 운영 Alloy. 설정을 이미지에 넣고 태그(커밋 SHA)로 되돌린다. 비밀값은 실행할 때 환경 변수로만 받는다.
# 베이스는 저장소 최상위 compose.yaml의 로컬 Alloy와 같은 버전·digest여야 한다(test/image.sh가 비교한다). digest는 여러 아키텍처를 포함한다.
FROM grafana/alloy:v1.22.0@sha256:9acc2529bc1edb7f5b2bd801dd8334ebc80c158e3a9e5526ecd7c9a273d43189

# 실행하는 사용자가 설정과 스크립트를 바꿀 수 없게 root 소유의 읽기 전용으로 넣는다
COPY --chmod=0444 config.alloy /etc/alloy/config.alloy
COPY --chmod=0555 entrypoint.sh /entrypoint.sh

# 이 태그에 사용량 exporter 이미지가 함께 있다는 표시(#107). deploy.sh가 이 라벨로 exporter를 켤지 정한다
LABEL org.jg4seasons.usage-exporter="1"

# 이미지에 있는 alloy 사용자. root로 실행하면 권한을 모두 뺐을 때(cap_drop: ALL) 데이터 폴더에 쓰지 못해 켜지지 않는다
USER 473:473
ENTRYPOINT ["/entrypoint.sh"]
