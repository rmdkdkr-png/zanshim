# 잔심 R36 · 첫 공개 시험판

네오지오 포켓 컬러판 《Samurai Shodown! 2》를 안드로이드에서 한글과 15인 채색으로 즐길 수 있습니다. 기본 화면은 16:9입니다. 일반 대전과 리그를 지원합니다.

| 받을 파일 | 쓰는 방법 |
| --- | --- |
| [① 잔심 본앱 APK](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/zanshim-r36-arm64.apk) | 64비트 ARM 안드로이드에 설치합니다. 직접 보유한 포켓 컬러 원본이 있는 폴더를 선택하고 시작하면 한글과 채색이 적용됩니다. |
| [② 추출앱 1.6 APK](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/ngpss2plus-extract-7.apk) | 아케이드 음성·효과음이 필요할 때 설치합니다. 직접 보유한 사쇼 2 또는 4의 아케이드 ROM을 열고 **파일로 저장**을 선택합니다. 잔심의 **설정 → 롬·팩 선택 → 파일 선택**에서 `ngpss2plus-pack.zip`을 엽니다. |
| [③ 경량 모션팩](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/Zanshim-Motion-98.zmp) | 동작 사이에 중간 자세를 더합니다. 파일을 등록하고 게임 시작 전에 체크를 켜거나 끌 수 있습니다. 기본 채색은 양쪽 모두 작동합니다. |

### 플레이에 필요한 ROM 1개

**네오지오 포켓 컬러판 《Samurai Shodown! 2 – Pocket Fighting Series (World) (En,Ja)》**를 준비하세요. 잔심에서 원본을 선택하면 한글패치와 채색이 적용됩니다. 게임 ROM은 직접 준비하며, 아래 링크에서 보유한 파일의 정보를 대조할 수 있습니다.

| 압축을 푼 게임 파일 기준 | R36 호환판 |
| --- | --- |
| 크기 | 2,097,152바이트 (2 MiB) |
| CRC32 | `4F7FB156` |
| MD5 | `8d6a36acd3b171970d87d2fca6796a4a` |
| SHA-1 | `2ec4da369d3b91af15defa64429bd9daac7ee9b5` |

같은 제목과 크기로 등록된 다른 덤프(`58A62FB2`)는 R36에서 지원하지 않습니다. 파일명이 같을 때는 압축을 푼 파일의 CRC32로 구별하세요. [MAME 카트리지 기록](https://github.com/mamedev/mame/blob/ccc8b7dcbe95d5ee34cf2a45fa625e6edc1601eb/hash/ngpc.xml#L1373-L1381) · [No-Intro 호환판 기록](https://github.com/libretro-mirrors/nointro-db/blob/9a272e439adaeeaaa60943f73b417e0c391116dc/SNK%20-%20Neo%20Geo%20Pocket%20Color.dat#L590-L593) · [다른 덤프 기록](https://github.com/libretro/libretro-database/blob/349eee8f742f3990570f210b2f15da7614acab88/metadat/no-intro/SNK%20-%20Neo%20Geo%20Pocket%20Color.dat#L614-L620)

### 무대·음성을 추가하는 선택 ROM

원하는 작품의 아케이드 ZIP만 **설정 → 롬·팩 선택**에 등록하세요. 본앱이 ZIP 안의 부품을 읽습니다. 각 작품의 데이터베이스에서 세트명과 부품별 CRC를 대조할 수 있습니다.

| 작품 | 등록할 ZIP | 잔심에 추가되는 내용 |
| --- | --- | --- |
| [사무라이 쇼다운](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=samsho) | `samsho.zip` | 무대 13곳과 BGM |
| [사무라이 쇼다운 II](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=samsho2) | `samsho2.zip` | 무대 17곳, BGM, 대전 음성·효과음 |
| [사무라이 쇼다운 III](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=samsho3) | `samsho3.zip` | 무대 15곳과 BGM |
| [사무라이 쇼다운 IV](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=samsho4) | `samsho4.zip` | 무대 10곳, BGM, 기합·피격 음성 |
| [사무라이 쇼다운 V 스페셜](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=samsh5sp) | `samsh5sp.zip` | 무대 12곳과 BGM |
| [사무라이 쇼다운 64](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=sams64) | `sams64.zip` | 심판이 유가의 이름을 부르는 음성 |
| [사무라이 스피리츠 2 아수라참마전](https://adb.arcadeitalia.net/dettaglio_mame.php?game_name=sams64_2) | `sams64_2.zip` | 심판이 아수라·모로즈미의 이름을 부르는 음성 |

사쇼 II·IV의 대전 음성·효과음은 본앱에서 직접 읽거나, 추출앱 1.6에서 **파일로 저장**한 `ngpss2plus-pack.zip`으로 등록할 수 있습니다. 앱에서도 **설정 → 게임 자료·정보 → 필요 ROM 정보**에서 같은 목록을 볼 수 있습니다.

### 이번 판에서 바뀐 점

- 쥬베이의 대기 자세와 칼끝, 15명의 캐릭터 채색, 후지산 무대의 와이드 배경이 사용자가 넣은 ROM에서 원작 도트를 읽습니다.
- 제로 스페셜 아케이드 ZIP의 추가 무대 BGM 재생에는 BSD 라이선스의 음원 변환 코드를 사용합니다. 실제 ZIP에서 서로 다른 아홉 곡의 첫 1초를 이전판과 대조해 출력이 같음을 확인했습니다.
- 리그에서 시간 종료와 분노폭발이 겹칠 때 불기둥이 옛 화면 경계에서 잘리던 경우를 수정했습니다. 와이드 무대에서 삼각점프는 양쪽 벽에 붙어 발동합니다.

ARM64 APK 서명과 소스 빌드를 대조했습니다. 설치와 대전 실행은 x86_64 안드로이드 에뮬레이터에서 확인했습니다. ARM64 실물폰 검증은 남아 있습니다. 갈포드 모즈오토시의 분홍·초록 점멸 제보는 아직 같은 장면에서 재현하지 못했습니다.

[본앱 전체 대응 소스와 빌드 스크립트](https://github.com/rmdkdkr-png/zanshim/releases/download/r36/zanshim-r36-player-source.zip) · [추출기 대응 소스](https://github.com/rmdkdkr-png/zanshim/tree/main/extractor) · [라이선스와 제작 출처](https://github.com/rmdkdkr-png/zanshim/blob/main/THIRD_PARTY_NOTICES.md)
