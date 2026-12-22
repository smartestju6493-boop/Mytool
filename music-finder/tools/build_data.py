"""web/data/labels.json 만들기: 모델의 스타일·분위기 이름에 한국어 이름과 검색어를 붙인다.

python tools/build_data.py <discogs-effnet json> <moodtheme json>
"""

import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))

# 분위기·주제 56가지 중 화면에 보여줄 것. 이 모델은 분위기 구분이 아주 정확하지는 않아서,
# 표본 307곡을 들어 봤을 때 그럴듯했던 것만 쓴다. 나머지(광고, 예고편 등)는 None
MOODS = dict.fromkeys(
    "action adventure advertising background ballad children commercial cool corporate deep documentary drama dramatic "
    "energetic fast fun funny game happy holiday melodic motivational movie party positive relaxing sad sexy slow sport "
    "trailer travel uplifting calm".split())
MOODS.update({
    "christmas": "크리스마스 같은", "dark": "어두운", "dream": "몽환적인", "emotional": "감성적인", "epic": "웅장한",
    "film": "영화 같은", "groovy": "그루비한", "heavy": "묵직한", "hopeful": "희망찬", "inspiring": "벅차오르는",
    "love": "사랑스러운", "meditative": "명상적인", "melancholic": "애틋한", "nature": "자연 같은", "powerful": "강렬한",
    "retro": "레트로한", "romantic": "로맨틱한", "soft": "부드러운", "soundscape": "공간감 있는", "space": "우주적인",
    "summer": "여름 같은", "upbeat": "경쾌한",
})


def main(effnet, moodtheme):
    styles = {}
    with open(os.path.join(HERE, "styles_ko.txt"), encoding="utf-8") as file:
        for line in file:
            line = line.rstrip("\n")
            if not line.strip() or line.startswith("#"):
                continue
            name, value = line.split(" = ", 1)
            korean, _, query = value.partition(" | ")
            styles[name] = (korean.strip(), query.strip())
    with open(effnet, encoding="utf-8") as file:
        classes = json.load(file)["classes"]
    with open(moodtheme, encoding="utf-8") as file:
        moods = json.load(file)["classes"]
    missing = [c for c in classes if c not in styles] + [m for m in moods if m not in MOODS]
    extra = [s for s in styles if s not in classes]
    if missing or extra:
        sys.exit("이름이 맞지 않아요: 빠짐 %s / 남음 %s" % (missing, extra))
    out = {
        "styles": [],
        "moods": [{"en": m, "ko": MOODS[m]} for m in moods],
    }
    for c in classes:
        group, style = c.split("---")
        korean, query = styles[c]
        out["styles"].append({"g": group, "en": style, "ko": korean, "q": None if query == "-" else query or style.lower()})
    path = os.path.join(HERE, "..", "web", "data", "labels.json")
    with open(path, "w", encoding="utf-8") as file:
        json.dump(out, file, ensure_ascii=False, separators=(",", ":"))
    print("labels.json: 스타일 %d개, 분위기 %d개" % (len(out["styles"]), len(out["moods"])))


if __name__ == "__main__":
    main(*sys.argv[1:3])
