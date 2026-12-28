# Mytool

실제로 쓰려고 만든 프로그램 모음이에요.

## 프로그램 목록

| 프로그램 | 하는 일 | 환경 | 실행 |
|---|---|---|---|
| [비슷한 음악 찾기](music-finder/) | 들려준 음악과 소리의 느낌이 비슷한 곡을 찾아 유튜브로 이어 들려줘요 | Windows, Python 3.8+, Chrome이나 Edge | `start.bat` 더블클릭 |
| [음악 이름 정리](music-name-organizer/) | 유튜브 제목 그대로인 음악 파일 이름을 `제목 - 가수`로 바꾸고 한 폴더로 모아요. USB로 연결한 휴대폰도 돼요 | Windows | `start.bat` 더블클릭 |
| [디스크 정리 도우미](disk-cleanup-helper/) | PC 전체에서 크고 오래 안 쓴 폴더·파일을 찾아 브라우저에서 보여줘요 | Windows, Python 3.8+ | `start.bat` 더블클릭 |
| [음악](music-player/) | 폰에 있는 음악을 재생하면서 지금 부르는 가사 줄을 켜 줘요 | 안드로이드 8.0+ | `music-player.apk`를 폰에 설치 |
| [이미지 편집기](image-editor/) | 브라우저에서 쓰는 포토샵 비슷한 이미지 편집기예요 (만드는 중) | Windows, Node.js 20.19+ | `start.bat` 더블클릭 |

## 내려받기

- **처음 받을 때:** 이 페이지 위쪽의 초록색 **Code** 버튼 → **Download ZIP** → 압축 풀기 → 쓰려는 프로그램 폴더로 들어가기
- **git을 쓴다면:** `git clone https://github.com/smartestju6493-boop/Mytool.git` 후 `git pull`로 업데이트

## 폴더 규칙 (새 프로그램을 추가할 때)

- 프로그램마다 폴더 하나를 만들고, 이름은 영문 소문자와 `-`로 지어요. 예: `disk-cleanup-helper`
- 폴더 안에는 다음을 둬요.
  - `README.md`: 무엇을 하는지, 실행 방법, 주의할 점
  - 바로 실행하는 파일: `start.bat`처럼 더블클릭하는 파일
  - `src/`: 고칠 때 손대는 원본 (실행 파일을 만들어 내는 구조일 때만)
- 위 **프로그램 목록** 표에 한 줄을 추가해요.
- 실행하면서 생기는 결과물(리포트, 로그, 개인 파일 경로가 담긴 파일)은 올리지 않아요. `.gitignore`에 넣어 두세요.
