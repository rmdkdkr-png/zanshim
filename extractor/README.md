# 잔심 추출기 1.8

보유한 아케이드 ZIP으로 잔심 R37의 교체 무대와 배경음악을 등록합니다. 사쇼 1(`samsho.zip`) 13곳, 2(`samsho2.zip`) 17곳, 3(`samsho3.zip`) 15곳, 4(`samsho4.zip`) 10곳, 제로 스페셜(`samsh5sp.zip`) 12곳으로 모두 67곳입니다. 가진 작품만 등록해도 됩니다. 사쇼 2·4의 대전 음성·효과음은 별도 파일로도 추출할 수 있습니다. 포켓 컬러판 본 롬은 잔심 앱에서 등록합니다.

## Android 빌드

응용 프로그램 ID는 `com.ngpss2plus.extract`, 버전 코드는 9입니다. 빌드 도구는 JDK 21, Gradle 8.14.3, Android Gradle Plugin 8.5.2, Android SDK Platform 34와 Build Tools 34.0.0입니다. `JAVA_HOME`과 `ANDROID_HOME`을 로컬 설치 경로로 설정한 뒤 이 폴더에서 실행합니다.

```sh
gradle :extract:assembleRelease
```

서명 전 결과는 `extract/build/outputs/apk/release/extract-release-unsigned.apk`에 생깁니다. APK를 기기에 설치하려면 Android SDK의 apksigner로 자신의 키로 서명합니다. 앱과 추출기가 공유하는 압축기 판독 코드와 ROM 판별표는 `app/src/main/java/com/ngpss2plus/pocketcore/`의 Java 파일 두 개입니다. Gradle은 이 두 파일을 추출 모듈에 포함합니다.

## 호환되는 플레이어

**잔심 R37**은 ‘롬 폴더 고르기’ 또는 ‘ROM 스캔’ 뒤 ‘잔심으로 보내기’를 누르고 잔심에서 목록을 확인해 ‘열기’를 누르면 됩니다. 추출기는 ZIP의 ROM 칩 정보를 확인한 뒤 읽기 권한을 넘깁니다. 잔심은 기기에 등록한 원본 ZIP으로 무대와 곡을 읽으므로 ZIP을 현재 위치에 보관하세요. ‘ROM 스캔’으로 등록한 경우 추출기와 해당 저장소 권한도 유지하세요.

사쇼 2·4의 대전 소리를 다른 기기로 옮기려면 ‘소리팩 만들기’ → ‘소리팩 파일로 저장’을 이용하세요. 이 파일을 `ngpss2plus-pack.zip` 이름으로 잔심 설정 → 롬·팩 선택 → 파일 선택에서 엽니다. 무대와 곡은 해당 기기에서 보유한 아케이드 ZIP을 등록해야 합니다.

**NGP SS2 Plus 86** 사용자는 상단 ‘대상 앱’에서 NGP SS2 Plus를 선택하세요. 이 모드는 흑백판과 포켓 컬러판을 이용한 신캐 EX, 사쇼 1·2 무대, 사쇼 2·4 음성, 사쇼 1~4 배경음악 팩을 만들고 ‘NGP SS2 Plus 로 보내기’로 전달합니다. 기존 1.6에서 이미 만들어 둔 팩도 이 모드에서 다시 열 수 있습니다.

**잔심 R34·R35**에서는 추출기의 ‘파일로 저장’으로 `ngpss2plus-pack.zip` 이름을 유지해 저장하고, 잔심의 파일 열기에서 이 ZIP을 선택합니다. 잔심이 이 형식에서 받는 항목은 사쇼 2·4의 짧은 음성·효과음입니다. ZIP에 함께 들어 있는 배경음악·무대·EX의 가져오기는 NGP SS2 Plus 86 기능입니다.

## 라이선스

추출기 소스의 라이선스는 GPL-2.0-or-later입니다. [LICENSE](LICENSE)에 전문이 있고, [NOTICE](NOTICE)에 Fuse Z80 코드의 저작권 표기와 LZMA 디코더의 출처가 있습니다. 추출한 게임 자료의 권리는 별도입니다.
