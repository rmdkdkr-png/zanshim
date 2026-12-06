# 구성요소별 라이선스와 출처

## 이 저장소에서 받을 수 있는 소스

**NGP SS2 Plus 추출 1.6**은 GPL-2.0-or-later입니다. 이 저장소에는 해당 APK를 빌드하는 Java 소스, Android 리소스, Gradle 설정이 들어 있습니다. 압축 판독에는 Igor Pavlov의 공개 도메인 LZMA 참조 디코더에서 옮긴 부분이 있고, 곡 생성에는 Fuse의 Z80 코어를 Java로 옮긴 부분이 있습니다. 권리자별 이름과 원래 고지는 추출기 폴더에 보존했습니다. [소스](extractor/) · [원래 고지](extractor/NOTICE) · [라이선스 전문](extractor/LICENSE)

**R35 삼각점프 패치**는 잔심에서 수정한 Beetle NeoPop 기반 코어의 `ss2wide_motion.inc`에 적용하는 변경입니다. R34 대응 소스에서 적용 결과를 R35와 대조했습니다. [패치](patches/r35-wide-wall-jump.patch) · [코어에 동봉된 GPL 전문](LICENSES/GPL-2.0.txt)

## 본앱 R35에 사용한 구성요소

| 구성요소 | 출처와 고지 |
| --- | --- |
| 에뮬레이션 코어 | 수정한 Beetle NeoPop과 Mednafen 코드. 파일별 고지와 코어의 [GPL 전문](LICENSES/GPL-2.0.txt)이 적용됩니다. |
| 오디오·공통 라이브러리 | Blip_Buffer와 T6W28에는 LGPL-2.1 이상, Stereo_Buffer에는 GPL-2.0 이상의 고지가 있습니다. libretro-common에는 파일별 MIT 고지가 있습니다. [LGPL 전문](LICENSES/LGPL-2.1.txt) |
| 화면 필터 | Hyllian의 xBR 및 Lior Halphon의 OmniScale. [Hyllian MIT 고지](LICENSES/Hyllian-MIT.txt) · [Lior Halphon MIT 고지](LICENSES/Lior-Halphon-MIT.txt) |
| Vorbis 디코더 | Sean Barrett의 stb_vorbis. 소스에 MIT와 공개 도메인 중 선택할 수 있는 조건이 있습니다. [원래 고지](LICENSES/stb_vorbis.txt) |
| Neo Geo 무대 변환 표 | MAME CMC50 표 2,304바이트. 권리자는 S. Smith, David Haywood, Fabio Priuli이며 고지는 BSD-3-Clause입니다. [APK의 원래 고지](LICENSES/SS5-CMC-LICENSE.txt) |
| Neo Geo 음원 변환 | 제로 스페셜의 아케이드 ZIP에서 추가 무대 76~87의 배경음악 9곡을 바로 재생할 때, 기판 순서로 저장된 음악 프로그램과 악기 샘플을 풀어 읽습니다. R35의 `SpecialSoundBoard.java`에는 FBNeo 이식으로 기록돼 있습니다. 같은 결과를 내는 MAME 구현도 있지만 실제 이식 경로에 해당하는 고지와 배포 조건을 확인 중입니다. 기본 게임 소리와 사쇼 2·4 효과음은 별도 경로를 씁니다. [FBNeo 고지](LICENSES/FBNeo.txt) · [MAME M1](https://github.com/mamedev/mame/blob/cd7817b220fdcc67da96dd51710123212174fb81/src/devices/bus/neogeo/prot_cmc.cpp) · [MAME PCM2](https://github.com/mamedev/mame/blob/cd7817b220fdcc67da96dd51710123212174fb81/src/devices/bus/neogeo/prot_pcm2.cpp) |
| 글꼴 | 갈무리와 고운바탕, SIL Open Font License 1.1. [갈무리](LICENSES/OFL-Galmuri.md) · [고운바탕](LICENSES/OFL-GowunBatang.txt) |

## 게임 자료와 대응 소스

잔심의 한글패치는 프로젝트 제작자가 작성했습니다. 본앱은 사용자가 선택한 원본 카트리지에 패치를 적용합니다.

- **쥬베이 대기 자세**. 두 칼을 들고 대기하는 40×40도트 자세 6개를 실행 중인 게임 화면의 캐릭터 데이터에서 받아 두었습니다. 이 중 두 자세의 칼끝 8도트를 손봤고, 대기 자세 사이를 이을 그림 6개도 만들었습니다. 이 보정용 배열은 R35 본앱 코어에 들어 있습니다.
- **후지산 와이드 배경**. 게임의 배경 화면에서 조립한 352×112도트 배열과 색표가 R35 본앱에 들어 있습니다. 쥬베이 대기 자세와 이 배경의 재배포 근거는 확인 중입니다. 원작 게임 및 상표의 권리는 각 권리자에게 있습니다.
- **선택 모션팩**. `Zanshim-Motion-98.zmp`에는 12,583개 자세 전환에 쓰는 영역 표시, 앞·뒤 자세 선택값, 도트 이동량 등이 들어 있습니다. 실행 중인 게임에서 색과 도트를 읽어야 완성된 모습이 나옵니다. 모션팩은 별도 파일로 제공하는 구조입니다.

본앱의 코어·프런트엔드·Java 소스와 빌드 자료는 R35 후보에 맞춰 정리했습니다. DEX와 네이티브 코드 및 Android 리소스를 대조했으며, 공개 소스만으로 최종 설치 APK를 조립하는 과정은 남아 있습니다. 실행 파일을 공개할 때에는 해당 버전의 GPL 적용 코드와 빌드에 쓰는 스크립트를 함께 제공하는 방식을 준비하고 있습니다. [GPLv2 제3조](https://opensource.org/license/gpl-2.0)
