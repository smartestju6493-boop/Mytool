# AI 모델

이 폴더의 `.onnx` 파일은 프로그램이 처음 켜질 때 자동으로 내려받아요. 파일마다 SHA-256을 확인해서 원본과 다르면 쓰지 않아요.

만든 곳: [Music Technology Group, Universitat Pompeu Fabra](https://essentia.upf.edu/models.html) (Essentia models)
라이선스: [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). **비영리로만** 쓸 수 있고, 고치지 않은 원본 그대로 써요.

| 파일 | 하는 일 |
|---|---|
| `discogs-effnet-bsdynamic-1.onnx` | 소리를 1280개 숫자(소리 지문)로 바꾸고 음악 스타일 400가지를 알아봐요 |
| `mtg_jamendo_moodtheme-…onnx` | 몽환적인, 웅장한 같은 분위기 |
| `mood_happy / sad / relaxed / aggressive / party-…onnx` | 밝음, 슬픔, 잔잔함, 강렬함, 신남 |
| `voice_instrumental-…onnx` | 보컬 있는 곡과 연주곡 구분 |

> Alonso-Jiménez, P., Serra, X., & Bogdanov, D. (2022). *Music Representation Learning Based on Editorial Metadata from Discogs.* ISMIR 2022.
