# NGP SS2 Plus 추출 1.6

사용자가 고른 ROM을 휴대폰에서 읽어 신캐 EX 팩 한 개, 사쇼 1·2 무대 팩 두 개, 사쇼 2·4 음성·효과음 팩 두 개, 사쇼 1~4 배경음악 팩 네 개를 만듭니다. 준비된 자료를 `ngpss2plus-pack.zip`으로 저장할 수 있습니다.

## Android 빌드

응용 프로그램 ID는 `com.ngpss2plus.extract`, 버전 코드는 7입니다. 원래 추출 APK를 만들 때 사용한 도구는 JDK 21, Gradle 8.14.3, Android Gradle Plugin 8.5.2, Android SDK Platform 34와 Build Tools 34.0.0입니다. `JAVA_HOME`과 `ANDROID_HOME`을 로컬 설치 경로로 설정한 뒤 이 폴더에서 실행합니다.

```sh
gradle :extract:assembleRelease
```

서명 전 결과는 `extract/build/outputs/apk/release/extract-release-unsigned.apk`에 생깁니다. APK를 기기에 설치하려면 Android SDK의 apksigner로 자신의 키로 서명합니다. 앱과 추출기가 공유하는 압축기 판독 코드와 ROM 판별표는 `app/src/main/java/com/ngpss2plus/pocketcore/`의 Java 파일 두 개입니다. Gradle은 이 두 파일을 추출 모듈에 포함합니다.

## 호환되는 플레이어

**NGP SS2 Plus 86**에서는 추출기의 ‘NGP SS2 Plus 로 보내기’로 팩을 전달합니다.

**잔심 R34·R35**에서는 추출기의 ‘파일로 저장’으로 `ngpss2plus-pack.zip` 이름을 유지해 저장하고, 잔심의 파일 열기에서 이 ZIP을 선택합니다. 잔심이 이 형식에서 받는 항목은 사쇼 2·4의 짧은 음성·효과음입니다. ZIP에 함께 들어 있는 배경음악·무대·EX의 가져오기는 NGP SS2 Plus 86 기능입니다.

## 라이선스

추출기 소스의 라이선스는 GPL-2.0-or-later입니다. [LICENSE](LICENSE)에 전문이 있고, [NOTICE](NOTICE)에 Fuse Z80 코드의 저작권 표기와 LZMA 디코더의 출처가 있습니다. 추출한 게임 자료의 권리는 별도입니다.
