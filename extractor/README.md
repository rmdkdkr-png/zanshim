# 잔심 추출기 1.10

**잔심 R38**에서는 ‘ROM 스캔’을 누르거나 ‘롬 폴더 고르기’로 원본이 있는 폴더를 한 번 선택하세요. 스캔이 끝나면 추출기가 찾은 파일의 읽기 권한을 잔심에 전달합니다. R37에서는 ‘열기’ 확인이 한 번 표시됩니다.

포켓 컬러 사무라이 쇼다운! 2 본롬, 아케이드 사쇼 1·2·3·4·제로 스페셜 ZIP, 선택 모션팩 Zanshim-Motion-98.zmp를 확인합니다. 잔심은 등록한 ZIP에서 무대와 배경음악을 읽으므로 원본 파일을 같은 위치에 두세요. ‘ROM 스캔’으로 등록했다면 추출기와 저장소 읽기 권한도 유지하세요. 문서 선택기로 등록할 때는 계속 읽을 수 있는 폴더를 골라야 합니다.

## Android 빌드

응용 프로그램 ID는 `com.ngpss2plus.extract`, 버전 코드는 11입니다. 원래 추출 APK를 만들 때 사용한 도구는 JDK 21, Gradle 8.14.3, Android Gradle Plugin 8.5.2, Android SDK Platform 34와 Build Tools 34.0.0입니다. `JAVA_HOME`과 `ANDROID_HOME`을 로컬 설치 경로로 설정한 뒤 이 폴더에서 실행합니다.

```sh
gradle :extract:assembleRelease
```

서명 전 결과는 `extract/build/outputs/apk/release/extract-release-unsigned.apk`에 생깁니다. APK를 기기에 설치하려면 Android SDK의 apksigner로 자신의 키로 서명합니다. 앱과 추출기가 공유하는 압축기 판독 코드와 ROM 판별표는 `app/src/main/java/com/ngpss2plus/pocketcore/`의 Java 파일 두 개입니다. Gradle은 이 두 파일을 추출 모듈에 포함합니다.

## 호환되는 플레이어

**NGP SS2 Plus 86**에서는 ‘NGP SS2 Plus 전체팩’을 펼친 상태로 원본을 스캔한 뒤 ‘만들기’를 누릅니다. 1.6의 EX, 사쇼 1·2 무대, 사쇼 2·4 음성·효과음, 사쇼 1~4 배경음악을 포함하는 전체팩을 만들 수 있습니다. 기존 전체팩의 파일 저장과 Plus 전송도 지원합니다.

## 라이선스

추출기 소스의 라이선스는 GPL-2.0-or-later입니다. [LICENSE](LICENSE)에 전문이 있고, [NOTICE](NOTICE)에 Fuse Z80 코드의 저작권 표기와 LZMA 디코더의 출처가 있습니다. 추출한 게임 자료의 권리는 별도입니다.
