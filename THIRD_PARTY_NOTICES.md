# 잔심 R37의 구성요소와 출처

| 구성요소 | 적용 범위와 자료 |
| --- | --- |
| 게임 코어 | 수정한 Beetle NeoPop·Mednafen과 잔심의 게임 처리가 들어갑니다. 원래 고지와 변경 소스, 네이티브·Java 빌드 절차는 본앱과 함께 제공합니다. [GPL 전문](LICENSES/GPL-2.0.txt) · [R37 대응 소스](https://github.com/rmdkdkr-png/zanshim/releases/download/r37/zanshim-r37-player-source.zip) |
| 오디오 및 공통 라이브러리 | Blip_Buffer와 T6W28은 LGPL-2.1 이상, Stereo_Buffer는 GPL-2.0 이상, libretro-common은 파일별 MIT 고지를 따릅니다. [LGPL 전문](LICENSES/LGPL-2.1.txt) |
| 화면 필터와 Vorbis | Hyllian의 xBR, Lior Halphon의 OmniScale 및 Sean Barrett의 stb_vorbis를 사용합니다. [xBR](LICENSES/Hyllian-MIT.txt) · [OmniScale](LICENSES/Lior-Halphon-MIT.txt) · [stb_vorbis](LICENSES/stb_vorbis.txt) |
| 제로 스페셜 음원·무대 | R37은 MAME 0.266의 BSD-3-Clause 원전에서 CMC50 M1·PCM2 음원 변환기를 만들었습니다. 아케이드 무대 그래픽을 읽는 CMC50 표에도 별도 BSD 고지가 있습니다. S. Smith, David Haywood, Fabio Priuli의 고지와 해당 원전 주소를 동봉합니다. [음원](LICENSES/SS5-AUDIO-LICENSE.txt) · [무대](LICENSES/SS5-CMC-LICENSE.txt) |
| 추출기 1.7 | GPL-2.0-or-later. Fuse에서 이식한 Z80 코드와 Igor Pavlov의 공개 도메인 LZMA 디코더를 사용합니다. [추출기 소스와 빌드](extractor/) · [원래 고지](extractor/NOTICE) |
| 글꼴 | 갈무리와 고운바탕을 포함합니다. [갈무리 OFL](LICENSES/OFL-Galmuri.md) · [고운바탕 OFL](LICENSES/OFL-GowunBatang.txt) |
| 쿠로코 한국어 호명 · elevenlabs.io | 유가·아수라·모로즈미·시키의 한국어 이름 음성은 프로젝트에서 ElevenLabs로 생성했습니다. [음성 고지](LICENSES/KUROKO-VOICE.txt) · [생성 음성 공개 조건](https://elevenlabs.io/docs/help-center/legal/can-i-publish-the-content-i-generate-on-the-platform) |

## 게임 자료

원작 게임과 상표의 권리는 각 권리자에게 있습니다. 사용자는 보유한 원본을 등록하고, 잔심이 프로젝트 제작자의 한글패치를 적용합니다. 아케이드 음악과 효과음을 사용하려면 해당 아케이드 자료도 직접 준비합니다.

15명의 원작 캐릭터 윤곽과 후지산 무대의 원본 배경 도트는 플레이할 때 ROM에서 읽습니다. 본앱에는 채색에 쓰는 색 선택과 부위 보정, 쥬베이 칼끝과 중간 동작을 복원하는 지시를 담았습니다. 선택 모션팩은 12,583개 전환의 영역, 앞뒤 자세 선택, 이동량으로 구성됩니다. 픽셀을 찍거나 부위를 분류하는 작업용 편집기는 제작자가 별도로 사용합니다.

이전 R35에서 제로 스페셜 음원 변환에 사용했던 FBNeo의 고지는 비교 기록으로 남겨 둡니다. R36부터 변환기는 위 MAME 원전으로 교체했습니다. [기존 고지](LICENSES/FBNeo.txt)

릴리즈 글의 대전·리그 화면과 대기 자세 GIF는 게임 플레이를 소개하는 자료입니다. 원작 캐릭터와 무대 그림의 권리는 각 권리자에게 있습니다.
