# 웹 이미지 편집기 계획 (v0.2)

브라우저에서 동작하는 포토샵 비슷한 이미지 편집기. 1단계(계획) 결과이며, 진행하면서 결정이 바뀌면 이 문서를 고친다.

## 진행 상황

| 단계 | 상태 | 메모 |
|---|---|---|
| 1 계획 | ✅ 2026-12-21 | |
| 2 뼈대 | ✅ 2026-12-21 | `image-editor` 브랜치. 테스트 38개 통과, 헤드리스 Chrome으로 열기·휠 확대·스페이스 이동 확인 |
| 3 레이어 | 다음 | |

**작업 방식 (2026-12-21~)**: 채팅으로 수정을 부탁하면 클라우드 작업 공간의 Mytool 저장소(`image-editor` 브랜치)에서 고치고 테스트한 뒤, 바뀐 파일을 PC의 `C:\Users\smart\project\image-editor`에 바로 복사한다. PC에서는 `dev.bat`(Vite 개발 서버)을 띄워 두므로 브라우저에 곧바로 반영된다. 바뀐 내용은 GitHub 브랜치에도 올린다. PC 쪽 파일을 사용자가 직접 고쳤을 수 있으니, 덮어쓰기 전에 수정 시각을 확인한다.

**2단계에서 정한 구현 세부**
- 버전: Vite 8, React 19, TypeScript 7, Vitest 5, 아이콘은 lucide-react, 린트는 oxlint (Vite 기본 템플릿 기준)
- 화면 합성: 레이어들은 문서 크기 버퍼 하나에 합쳐 두고(`Compositor`), 문서 내용(`contentVersion`)이 바뀔 때만 다시 합친다. 확대·이동 때는 이 버퍼에서 화면에 보이는 부분만 잘라 그린다. 블렌드 모드가 체크무늬가 아니라 아래 레이어와 섞이도록 하려는 구조다.
- 이미지를 열 때는 화면에 맞추되 100%를 넘기지 않는다. `Ctrl+0`(화면 맞춤)은 작은 이미지도 키운다.
- 문서가 화면 밖으로 완전히 사라지지 않게 최소 64px은 화면에 남긴다.
- 가운데(휠) 버튼으로 끌어도 화면이 이동한다.
- 단축키는 한글 입력 상태에서도 동작하도록 `e.key`가 아니라 물리 키(`e.code`)로 판단한다.
- React는 `useEditor(selector)`로 필요한 값만 구독한다. 마우스만 움직일 때는 화면을 다시 그리지 않는다.
- `start.bat`은 `package-lock.json`이 바뀌었을 때만 `npm install`을 다시 하고, 실행할 때마다 빌드한 뒤 `vite preview`로 연다.

## 확정된 결정

| 항목 | 결정 |
|---|---|
| 플랫폼 | 웹 브라우저. Windows PC의 Chrome/Edge 기준, 다른 최신 브라우저도 동작 |
| 기술 스택 | TypeScript, React, Vite, HTML Canvas 2D. WebGL은 필요해질 때만 |
| 테스트 | Vitest. 편집 로직은 UI와 분리해 브라우저 없이 테스트 |
| 코드 위치 | GitHub `Mytool` 저장소의 `image-editor/` 폴더 (실사용 프로그램 규칙) |
| 실행 방식 | 둘 다: GitHub Pages 주소로 열기 + 내 PC에서 `start.bat` |
| 입력 장치 | 마우스 기준. 펜 필압·터치 제스처는 넣지 않음 (Pointer Events를 써서 펜도 마우스처럼은 동작) |
| 레이어 유지 저장 | 필터 다음 단계에서 자체 프로젝트 파일로 |
| 이동 동작 | 포토샵처럼 보존. 레이어마다 위치값(x, y)을 둬서 캔버스 밖으로 나가도 잘리지 않음 |
| UI 언어 | 한국어 메뉴·툴팁, 단축키는 포토샵과 같게 |
| 상태 관리 | 별도 라이브러리 없이 엔진의 subscribe + React `useSyncExternalStore` |

## 설계 원칙

1. **편집 엔진(core)과 화면(ui)을 나눈다.** `src/core`는 React를 모르는 순수 TypeScript다. React는 엔진에 명령을 보내고 상태를 구독해 그리기만 한다. 그래서 레이어·히스토리·필터를 브라우저 없이 테스트할 수 있다.
2. **문서를 바꾸는 모든 동작은 명령(Command)으로 실행한다.** 레이어 추가, 브러시 한 획, 이동 등은 전부 `editor.execute(command)`를 거친다. 레이어 단계부터 이렇게 짜 두면 Undo/Redo 단계에서는 히스토리 스택과 단축키만 붙이면 된다.
3. **좌표계는 두 개.** 문서 좌표(이미지 픽셀)와 화면 좌표(마우스 위치). 둘 사이 변환은 `Viewport` 한 곳에서만 한다.
4. **화면은 필요할 때만 다시 그린다.** 바뀐 것이 있으면 dirty 표시 → 다음 `requestAnimationFrame`에서 한 번만 합성한다.

## 폴더 구조

```
Mytool/
├─ .github/workflows/image-editor-pages.yml   # GitHub Pages 배포 (워크플로는 저장소 루트에 있어야 함)
└─ image-editor/
   ├─ index.html
   ├─ package.json · vite.config.ts · tsconfig.json
   ├─ start.bat                  # 내 PC 실행용
   ├─ README.md
   ├─ docs/PLAN.md               # 이 문서 사본
   └─ src/
      ├─ main.tsx
      ├─ app/                    # 전체 레이아웃(왼쪽 도구 / 가운데 캔버스 / 오른쪽 패널), 전역 단축키
      ├─ core/                   # ── UI와 무관한 편집 엔진 (테스트 *.test.ts는 같은 폴더에) ──
      │  ├─ Editor.ts            # 진입점: 문서·히스토리·도구·뷰포트를 묶고 변경 이벤트를 낸다
      │  ├─ document/            # Document, Layer, layerOps(추가/삭제/순서/표시/불투명도)
      │  ├─ history/             # History 스택, Command 종류들
      │  ├─ surface/             # 픽셀 저장소 추상화 (브라우저: OffscreenCanvas / 테스트: 메모리 배열)
      │  ├─ render/              # Viewport(확대·이동·좌표 변환), Compositor(레이어 합성)
      │  ├─ tools/               # Tool 인터페이스, Hand, Brush, Eraser, Marquee, Move
      │  ├─ selection/           # 사각형 선택 (나중에 마스크로 확장)
      │  ├─ filters/             # 밝기·대비·흑백·블러: 픽셀 배열만 받는 순수 함수
      │  └─ io/                  # 이미지 열기, PNG/JPG 내보내기, (나중) 프로젝트 파일
      ├─ workers/filter.worker.ts  # 필터를 별도 스레드에서 실행
      ├─ ui/                     # React 컴포넌트: Toolbar, OptionsBar, CanvasView, LayersPanel, StatusBar, dialogs/
      └─ styles/
```

## 핵심 데이터 모델

```ts
type LayerId = string;                 // crypto.randomUUID()
type LayerKind = 'raster';             // 이후 'text' | 'shape'
type BlendMode = 'normal';             // 이후 'multiply' | 'screen' | 'overlay' ...

interface Rect { x: number; y: number; width: number; height: number }

interface Layer {
  id: LayerId;
  name: string;
  kind: LayerKind;
  visible: boolean;
  opacity: number;          // 0~1
  blendMode: BlendMode;
  x: number;                // 레이어 픽셀 영역의 왼쪽 위 (문서 좌표). 이동 = 이 값만 바뀜
  y: number;
  surface: PixelSurface;    // 레이어 픽셀. 필요하면 자동으로 커짐
}

interface EditorDocument {
  width: number;            // 캔버스 크기 = 내보낼 이미지 크기
  height: number;
  layers: Layer[];          // 0번이 맨 아래
  activeLayerId: LayerId | null;
  selection: Selection | null;   // MVP: { type: 'rect', rect: Rect }
}

interface PixelSurface {
  readonly width: number;
  readonly height: number;
  getPixels(rect: Rect): Pixels;          // { width, height, data: Uint8ClampedArray }
  putPixels(pixels: Pixels, x: number, y: number): void;
  resize(bounds: Rect): void;             // 표면 확장 (기존 픽셀 유지) — 브러시 단계에서 추가
}
```

**이동 보존 방식**: 새 레이어는 문서 크기, 위치 (0, 0)에서 시작한다. 이동 도구는 x, y만 바꾸므로 빠르고 손실이 없다. 브러시가 레이어 영역 밖(단, 캔버스 안)을 칠하면 레이어 표면을 그만큼 늘린다. 캔버스 바깥에는 칠할 수 없고(포토샵과 같음), 내보낼 때는 캔버스 영역만 합성한다.

### 히스토리

```ts
interface Command {
  label: string;                          // "브러시", "레이어 추가" ... (히스토리 패널 표시용)
  do(doc: EditorDocument): void;
  undo(doc: EditorDocument): void;
  readonly byteSize: number;              // 메모리 한도 계산용
  mergeWith?(next: Command): boolean;     // 불투명도 슬라이더 드래그처럼 연속 변경을 한 칸으로 합침
}

class History {
  past: Command[]; future: Command[];
  limit = { steps: 50, bytes: 500 MB };   // 넘으면 오래된 것부터 버림
  execute(cmd)   // do → past에 넣음 → future 비움 → 한도 확인
  undo(); redo(); canUndo; canRedo;
}
```

| Command | 저장하는 것 | 쓰는 곳 |
|---|---|---|
| LayerProps | 바뀐 속성의 이전/이후 값 | 표시, 불투명도, 이름, 블렌드 모드 |
| AddLayer / DeleteLayer | 레이어 객체와 순서 위치 (삭제 시 픽셀 포함) | 추가·삭제 |
| ReorderLayer | 이전/이후 순서 | 순서 변경 |
| MoveLayer | 이전/이후 x, y | 레이어 이동 |
| PixelPatch | 바뀐 사각형 영역의 이전/이후 픽셀 (+ 표면이 커졌으면 이전 크기) | 브러시, 지우개, 필터, 선택 영역 삭제·이동 |
| SetSelection | 이전/이후 선택 영역 | 선택 (포토샵도 선택을 히스토리에 넣음) |

픽셀 패치 만드는 법: 획을 시작할 때 레이어를 임시 캔버스에 통째로 복사해 두고(GPU 복사라 빠름), 획이 끝나면 칠한 범위의 사각형만 이전/이후로 잘라 저장한다. 화면 전체를 칠하지 않는 한 한 획에 드는 메모리는 작다.

## 화면과 도구 동작

- **화면 합성**: 가운데 캔버스 1장(기기 픽셀 비율 반영). 순서: 작업 영역 회색 → 투명 체크무늬 → 합성된 문서(보이는 레이어를 아래부터, 불투명도·블렌드 모드 적용) → 그리는 중인 획 → 선택 영역 점선 → 브러시 커서 원.
- **확대/축소**: 마우스 휠, 커서 위치 기준, 1%~3200%. 200% 이상이면 보간을 꺼서 픽셀이 또렷하게 보인다. Ctrl+0 화면 맞춤, Ctrl+1 100%. 브라우저 자체 확대(Ctrl+휠)는 막는다.
- **화면 이동**: 스페이스+드래그, 손 도구(H), 가운데 버튼 드래그.
- **브러시**: 크기·색·경도·불투명도. 경도는 원형 그라데이션 '도장'으로 표현하고 크기의 약 1/10 간격으로 찍어 선을 잇는다. 한 획은 별도 버퍼에 그린 뒤 획이 끝나면 불투명도를 적용해 레이어에 합친다. 그래서 한 획 안에서 겹친 부분이 진해지지 않는다(포토샵 동작). 선택 영역이 있으면 그 안에만 칠한다.
- **지우개**: 브러시 엔진을 그대로 쓰고, 합칠 때 '지우기' 합성(destination-out)을 쓴다.
- **사각형 선택**: 드래그, Shift=정사각형, Ctrl+A 전체, Ctrl+D 해제, Delete=선택 영역 지우기.
- **이동 도구**: 선택 영역이 없으면 레이어 전체(x, y 변경), 있으면 선택한 픽셀만 떼어 옮긴 뒤 내려놓는다. 방향키 1px, Shift+방향키 10px.
- **열기**: Ctrl+O(파일 선택)는 새 문서로 연다(바뀐 내용이 있으면 확인). 열린 문서 위로 끌어다 놓으면 새 레이어로 추가한다(레이어 단계부터. 2단계에서는 새 문서로 연다).
- **내보내기**: PNG / JPG(품질 선택, 투명한 부분은 흰색). Chrome·Edge에서는 '다른 이름으로 저장' 창, 그 밖에서는 다운로드. Ctrl+Shift+S. Ctrl+S는 나중에 프로젝트 파일 저장용으로 비워 둔다.

### 단축키 (포토샵과 같게)

V 이동 · M 사각형 선택 · B 브러시 · E 지우개 · H 손 · 스페이스(누르는 동안 손) · [ ] 브러시 크기 · Shift+[ ] 경도 · X 전경/배경색 교환 · D 기본색 · Ctrl+Z 실행 취소 · Ctrl+Shift+Z(또는 Ctrl+Y) 다시 실행 · Ctrl+A / Ctrl+D · Ctrl+O · Ctrl+Shift+S · Ctrl+0 / Ctrl+1 · Ctrl++ / Ctrl+- · Ctrl+Shift+N 새 레이어

## 필터 설계 (MVP 이후)

- 필터는 `(픽셀, 설정값) → 픽셀` 순수 함수다.
  - 밝기·대비: 256칸 조회표(LUT)로 계산해 매우 빠르다.
  - 흑백: 휘도 가중치로 회색 변환.
  - 블러: 상자 블러를 3번 반복해 가우시안을 근사한다(반경과 무관하게 속도 일정). 투명한 가장자리가 어두워지지 않도록 프리멀티플라이 알파로 계산한다.
- **Web Worker**: 픽셀 버퍼를 복사 없이 넘긴다(transferable).
  - 미리보기: 슬라이더를 움직이면 지금 화면에 보이는 영역만 화면 해상도로 계산한다. 작업 번호를 붙여, 늦게 도착한 오래된 결과는 버린다.
  - 적용: [적용]을 누르면 원본 해상도로 계산하고 진행률을 보여 준 뒤 PixelPatch로 기록한다. 선택 영역이 있으면 그 안에만 적용한다.
- 목표: 12MP(4000×3000) 사진에서 슬라이더를 움직여도 UI가 멈추지 않을 것.

## 메모리 기준

레이어 1장 = 가로 × 세로 × 4바이트. 12MP 사진이면 약 48MB다. 레이어 10장 + 히스토리가 1GB 안쪽에 들도록 히스토리 한도를 둔다. 아주 큰 이미지(약 50MP 이상)는 열 때 경고한다.

## 테스트 전략

- `core`는 `npm test`(Vitest)로 브라우저 없이 테스트한다. 픽셀 저장소를 `PixelSurface` 인터페이스로 감싸서, 테스트에서는 메모리 배열 구현을 쓴다.
- 대상: layerOps(추가/삭제/순서/표시/불투명도, 삭제 후 활성 레이어 처리), History(실행·취소·재실행·한도·합치기), Viewport(좌표 변환, 커서 기준 확대), 필터(알려진 입력 → 출력), 브러시 도장 간격 계산, 레이어 표면 확장.
- 화면 동작은 단계마다 직접 써 보며 확인한다. 필요해지면 Playwright로 E2E 테스트를 더한다.

## 실행과 배포

- **개발**: `npm install` → `npm run dev` (Vite 개발 서버)
- **내 PC**: `start.bat` 더블클릭 → Node.js 확인 → 처음이면 `npm install` → 빌드 → 로컬 서버를 띄우고 브라우저를 연다. PC에 Node.js LTS가 설치돼 있어야 한다.
- **GitHub Pages**: 저장소 루트의 Actions 워크플로가 `image-editor/`가 바뀔 때 빌드해 배포한다. 주소는 `https://smartestju6493-boop.github.io/Mytool/image-editor/` 형태. 저장소가 비공개면 Pages에 유료 플랜이 필요할 수 있어 배포 단계에서 확인한다.
- 어느 쪽이든 이미지는 브라우저 안에서만 처리되고 서버로 올라가지 않는다.

## 개발 단계

한 번에 한 단계씩 만들고, 직접 써 본 뒤 다음으로 넘어간다. 단계가 끝날 때마다 Mytool 저장소에 커밋하고 이 문서를 고친다.

| # | 단계 | 만드는 것 | 써 보고 확인할 것 |
|---|---|---|---|
| 1 | 계획 | 이 문서 | — |
| 2 | 뼈대 | Vite+React+TS+Vitest 초기화, 3분할 화면(왼쪽 도구 / 가운데 캔버스 / 오른쪽 레이어 패널), 이미지 열기(파일·드래그), 휠 확대/축소, 스페이스+드래그, 화면 맞춤/100%, 상태 표시줄(배율·좌표·크기), start.bat | 큰 사진도 확대/이동이 부드러운지, 커서 위치를 기준으로 확대되는지 |
| 3 | 레이어 | Document·Layer·layerOps + 테스트, 레이어 패널(추가/삭제/순서 드래그/표시/불투명도/이름), 섬네일. 변경은 모두 Command로 | 순서를 바꾸면 화면 합성이 바뀌는지, `npm test` 통과 |
| 4 | 브러시 | 옵션 바(크기·색·경도·불투명도), 전경/배경색, 획 버퍼, 브러시 커서 | 선택한 레이어에만 그려지는지, 빠르게 그어도 선이 끊기지 않는지 |
| 5 | Undo/Redo | History 스택, 단축키, 메모리 한도, (선택) 히스토리 패널 | 레이어·브러시 동작이 모두 되돌려지는지 |
| 6 | 지우개 | 브러시 엔진 재사용 | 지운 곳이 투명(체크무늬)으로 보이는지 |
| 7 | 사각형 선택 | 선택·해제·전체 선택, 점선 표시, 선택 안에만 칠하기, Delete | 선택 밖에 칠이 묻지 않는지 |
| 8 | 이동 | 레이어 이동(위치값, 잘림 없음), 선택한 픽셀 이동, 방향키 | 캔버스 밖으로 뺐다 다시 넣어도 그대로인지 |
| 9 | 저장·배포 | PNG/JPG 내보내기, 단축키 정리, GitHub Pages, start.bat 마무리 → **MVP 완료** | 내보낸 파일이 화면과 같은지 |
| 10 | 필터 | 밝기/대비, 흑백, 블러 + Web Worker + 미리보기/적용 | 12MP 사진에서 슬라이더가 끊기지 않는지 |
| 11 | 프로젝트 파일 | 레이어를 살린 저장/열기 (레이어별 PNG + 설정 JSON을 zip 하나로), Ctrl+S | 다시 열면 레이어·위치·불투명도가 그대로인지 |
| 12 | 텍스트 | 텍스트 레이어(내용·글꼴·크기·색을 나중에 고칠 수 있게) | |
| 13 | 도형 | 사각형/타원/선 도형 레이어 | |
| 14 | 블렌드 모드 | 곱하기, 스크린, 오버레이 등. Canvas 2D 합성 모드가 대부분 그대로 지원 | |

## 나중에 고려할 것

클립보드 붙여넣기(Ctrl+V)로 새 레이어, 이미지/캔버스 크기 조절, 자르기, 스포이트, 원형·올가미 선택(선택을 마스크로 확장), 레이어 그룹, 오프라인 설치(PWA), PSD 열기.
