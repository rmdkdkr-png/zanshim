# 잔심 R36 · 첫 공개 시험판

네오지오 포켓 컬러판 《Samurai Shodown! 2》를 안드로이드에서 한글과 15인 채색으로 즐길 수 있습니다. 기본 화면은 16:9입니다. 일반 대전과 리그를 지원합니다.

| 받을 파일 | 쓰는 방법 |
| --- | --- |
| [① 잔심 본앱 APK](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/zanshim-r36-arm64.apk) | 64비트 ARM 안드로이드에 설치합니다. 직접 보유한 포켓 컬러 원본이 있는 폴더를 선택하고 시작하면 한글과 채색이 적용됩니다. |
| [② 추출앱 1.6 APK](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/ngpss2plus-extract-7.apk) | 아케이드 음성·효과음이 필요할 때 설치합니다. 직접 보유한 사쇼 2 또는 4의 아케이드 ROM을 열고 **파일로 저장**을 선택합니다. 잔심의 **설정 → 롬·팩 선택 → 파일 선택**에서 `ngpss2plus-pack.zip`을 엽니다. |
| [③ 경량 모션팩](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/Zanshim-Motion-98.zmp) | 동작 사이에 중간 자세를 더합니다. 파일을 등록하고 게임 시작 전에 체크를 켜거나 끌 수 있습니다. 기본 채색은 양쪽 모두 작동합니다. |

### 원본 게임 확인

포켓 컬러판 **Samurai Shodown! 2 — Pocket Fighting Series (World)**의 압축을 푼 크기는 2,097,152바이트, CRC32는 `4F7FB156`, SHA-1은 `2ec4da369d3b91af15defa64429bd9daac7ee9b5`입니다. [MAME 카트리지 목록](https://github.com/mamedev/mame/blob/ccc8b7dcbe95d5ee34cf2a45fa625e6edc1601eb/hash/ngpc.xml#L1373-L1381)

### 이번 판에서 바뀐 점

- 쥬베이의 대기 자세와 칼끝, 15명의 캐릭터 채색, 후지산 무대의 와이드 배경이 사용자가 넣은 ROM에서 원작 도트를 읽습니다.
- 제로 스페셜 아케이드 ZIP의 추가 무대 BGM 재생에는 BSD 라이선스의 음원 변환 코드를 사용합니다. 실제 ZIP에서 서로 다른 아홉 곡의 첫 1초를 이전판과 대조해 출력이 같음을 확인했습니다.
- 리그에서 시간 종료와 분노폭발이 겹칠 때 불기둥이 옛 화면 경계에서 잘리던 경우를 수정했습니다. 와이드 무대에서 삼각점프는 양쪽 벽에 붙어 발동합니다.

ARM64 APK 서명과 소스 빌드를 대조했습니다. 설치와 대전 실행은 x86_64 안드로이드 에뮬레이터에서 확인했습니다. ARM64 실물폰 검증은 남아 있습니다. 갈포드 모즈오토시의 분홍·초록 점멸 제보는 아직 같은 장면에서 재현하지 못했습니다.

[본앱 전체 대응 소스와 빌드 스크립트](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/zanshim-r36-player-source.zip) · [추출기 대응 소스](https://github.com/rmdkdkr-png/zanshim/tree/main/extractor) · [라이선스와 제작 출처](https://github.com/rmdkdkr-png/zanshim/blob/main/THIRD_PARTY_NOTICES.md)
