# 잔심 R36 안드로이드 플레이어

이 소스는 ARM64 기기용 또는 x86_64 시험용 APK를 생성합니다. Java, 게임 코어, 화면·입력 프런트엔드, Android 리소스와 앱에 필요한 데이터가 포함되어 있습니다. 실행할 때 사용자가 보유한 원본 NGPC 게임을 선택합니다.

## 빌드

Python 3.9 이상, JDK 17, Android SDK Platform 34, SDK Build Tools 34.0.0과 NDK r27c가 필요합니다. 아래 명령은 압축을 푼 폴더에서 실행합니다. Windows에서는 소스 폴더 경로에 공백을 피하는 편이 좋습니다.

~~~text
python build.py --jdk /path/to/jdk17 --ndk /path/to/android-ndk-r27c --build-tools /path/to/android-sdk/build-tools/34.0.0 --android-jar /path/to/android-sdk/platforms/android-34/android.jar --abi all --out out
~~~

결과는 out/zanshim-r36-arm64-unsigned.apk 및 out/zanshim-r36-x86_64-unsigned.apk입니다. ARM64만 만들 때는 `--abi arm64-v8a`를 사용합니다. 원본 소스의 DEX 해시를 확인하려면 `--verify-release`를 추가합니다. 수정본도 같은 명령으로 빌드할 수 있습니다.

설치용 APK를 만들 때는 명령에 `--keystore /path/to/player-signing.p12`를 추가하세요. 암호는 apksigner 프롬프트에 입력할 수 있습니다. 자동화할 때는 해당 환경 변수 이름을 `--ks-pass-env`와 `--key-pass-env`로 전달합니다. 기존 설치본 위에 업데이트하려면 이전 설치본과 같은 서명이 필요합니다.

코어 ELF의 GNU build-id는 설치되는 ELF 내용으로 계산합니다. 따라서 NDK의 임시 디버그 경로가 달라져도 같은 코드와 데이터에는 같은 식별자가 붙습니다.

## 구성요소

| 폴더 | 내용 |
|---|---|
| core | NGPC 에뮬레이션과 잔심 게임 규칙 |
| frontend | 네이티브 화면 합성·터치·오디오 |
| java | Android UI와 칩 음원 재생, BSD 원전에서 272번 음원 표를 다시 생성하는 도구 |
| resources | Android 매니페스트와 아이콘·스타일 원본 |
| payload | 글꼴, 한국어 패치, 런타임 채색 정보, 무대 주소 자료와 표시용 자산 |
| LICENSES | 구성요소와 글꼴의 라이선스 고지 |
| tools | 설정 화면의 기호 일곱 개를 생성하는 Python 소스 |

각 소스 파일의 권리자·라이선스 표기를 함께 확인하세요. 게임 ROM과 경량 모션팩은 별도로 준비합니다.

캐릭터 윤곽과 타일 도트는 사용자가 선택한 원본 카트리지에서 읽습니다. `frontend/src/rom_color_decode.h`가 각 포즈와 타일의 원래 잉크를 따라가며 `rom_color_choices.deflate`에 든 채색값을 적용합니다. 위치·순서·검사값은 `rom_color_layout.h`, 캐릭터별 팔레트는 `trial_data.h`에서 확인할 수 있습니다. 설정 아이콘을 다시 그리려면 Pillow를 설치한 뒤 `python tools/generate_settings_icons.py`를 실행하세요.
