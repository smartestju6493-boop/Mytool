"""src/ 의 두 파일을 합쳐서 실행용 disk_cleanup_helper.py 한 파일을 만듭니다.

수정은 src/scanner_src.py (스캐너·서버) 와 src/report_template.html (리포트 화면) 에서 하고,
이 스크립트를 실행하세요:  python src/build.py
"""
from pathlib import Path

here = Path(__file__).resolve().parent
src = (here / "scanner_src.py").read_text(encoding="utf-8")
tpl = (here / "report_template.html").read_text(encoding="utf-8")
assert '"""' not in tpl and not tpl.endswith("\\"), "템플릿에 \"\"\" 가 있으면 안 돼요"
out = src.replace("__TEMPLATE__", tpl, 1)
target = here.parent / "disk_cleanup_helper.py"
target.write_text(out, encoding="utf-8", newline="\n")
print(f"만들었어요: {target} ({len(out):,}자)")
