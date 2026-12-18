"""產生測試用的 SCORM 套件到 samples/dist/：

- scorm12-single.zip：SCORM 1.2，一個 SCO，及格分數 80，有 5 秒的音檔（測 Range）
- scorm2004-two-units.zip：SCORM 2004 4th，兩個單元；第二個單元的資料夾是「第 2 單元」（中文加空白），
  整包外面多包一層資料夾 course-2004/（測後端找 imsmanifest.xml 的根目錄）

    python3 -I samples/build.py
"""
import io
import math
import struct
import sys
import wave
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
DIST = HERE / "dist"
SCO_JS = (HERE / "sco.js").read_text(encoding="utf-8")


def page_html(version: str, title: str, script_src: str, audio_src: str | None) -> str:
    audio = (
        f'<p>拖拉音檔進度會送 Range 請求：</p><audio controls preload="metadata" src="{audio_src}"></audio>'
        if audio_src
        else "<p>這個單元沒有音檔。</p>"
    )
    return f"""<!doctype html>
<html lang="zh-Hant" data-scorm="{version}">
<head>
<meta charset="utf-8">
<title>{title}</title>
<style>
  body {{ font-family: system-ui, sans-serif; margin: 0; padding: 32px; color: #1d2330; }}
  h1 {{ font-size: 22px; margin: 0 0 4px; }}
  #who {{ color: #687083; margin: 0 0 24px; }}
  section.page {{ min-height: 180px; }}
  nav {{ display: flex; gap: 8px; align-items: center; margin-top: 24px; }}
  button {{ font: inherit; padding: 6px 14px; }}
  #result {{ color: #1a7f37; }}
</style>
</head>
<body>
<h1>{title}</h1>
<p id="who">連線 LMS 中…</p>
<section class="page"><h2>1. 簡介</h2><p>這是測試用的 SCORM {version} 課程。換頁會記下目前頁數與 suspend_data，關掉再開會接著上次的位置。</p></section>
<section class="page" hidden><h2>2. 內容</h2>{audio}</section>
<section class="page" hidden><h2>3. 測驗</h2>
  <p>及格分數 80。選一個分數送出：</p>
  <button data-score="90">答對九題（90 分）</button>
  <button data-score="50">答對五題（50 分）</button>
  <p id="result"></p>
</section>
<nav>
  <button id="prev">上一頁</button><span id="pos"></span><button id="next">下一頁</button>
  <span style="flex:1"></span><button id="quit">結束學習</button>
</nav>
<script src="{script_src}"></script>
</body>
</html>
"""


def tone_wav() -> bytes:
    rate, seconds = 22050, 5
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"".join(
            struct.pack("<h", int(8000 * math.sin(2 * math.pi * 440 * i / rate))) for i in range(rate * seconds)))
    return buf.getvalue()


MANIFEST_12 = """<?xml version="1.0" encoding="UTF-8"?>
<manifest identifier="sample-12" version="1.0"
    xmlns="http://www.imsproject.org/xsd/imscp_rootv1p1p2"
    xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_rootv1p2">
  <metadata><schema>ADL SCORM</schema><schemaversion>1.2</schemaversion></metadata>
  <organizations default="org">
    <organization identifier="org">
      <title>範例課程：資訊安全入門（SCORM 1.2）</title>
      <item identifier="item1" identifierref="res1">
        <title>資訊安全入門</title>
        <adlcp:masteryscore>80</adlcp:masteryscore>
      </item>
    </organization>
  </organizations>
  <resources>
    <resource identifier="res1" type="webcontent" adlcp:scormtype="sco" href="index.html">
      <file href="index.html"/><file href="sco.js"/><file href="media/tone.wav"/>
    </resource>
  </resources>
</manifest>
"""

MANIFEST_2004 = """<?xml version="1.0" encoding="UTF-8"?>
<manifest identifier="sample-2004" version="1.0"
    xmlns="http://www.imsglobal.org/xsd/imscp_v1p1"
    xmlns:adlcp="http://www.adlnet.org/xsd/adlcp_v1p3"
    xmlns:imsss="http://www.imsglobal.org/xsd/imsss">
  <metadata><schema>ADL SCORM</schema><schemaversion>2004 4th Edition</schemaversion></metadata>
  <organizations default="org">
    <organization identifier="org">
      <title>範例課程：個資保護（SCORM 2004，兩個單元）</title>
      <item identifier="u1" identifierref="r1">
        <title>第 1 單元：什麼是個資</title>
        <imsss:sequencing><imsss:objectives>
          <imsss:primaryObjective objectiveID="u1-pass" satisfiedByMeasure="true">
            <imsss:minNormalizedMeasure>0.8</imsss:minNormalizedMeasure>
          </imsss:primaryObjective>
        </imsss:objectives></imsss:sequencing>
      </item>
      <item identifier="u2" identifierref="r2">
        <title>第 2 單元：日常怎麼保護</title>
      </item>
    </organization>
  </organizations>
  <resources>
    <resource identifier="r1" type="webcontent" adlcp:scormType="sco" href="unit1/index.html">
      <file href="unit1/index.html"/><dependency identifierref="shared"/>
    </resource>
    <resource identifier="r2" type="webcontent" adlcp:scormType="sco" href="第 2 單元/index.html">
      <file href="第 2 單元/index.html"/><dependency identifierref="shared"/>
    </resource>
    <resource identifier="shared" type="webcontent" adlcp:scormType="asset">
      <file href="shared/sco.js"/><file href="shared/tone.wav"/>
    </resource>
  </resources>
</manifest>
"""


def write_zip(path: Path, files: dict[str, bytes | str]) -> None:
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, content in files.items():
            z.writestr(name, content.encode("utf-8") if isinstance(content, str) else content)
    print(f"{path.relative_to(HERE.parent)}  {path.stat().st_size:,} bytes")


def main() -> None:
    DIST.mkdir(exist_ok=True)
    wav = tone_wav()
    write_zip(DIST / "scorm12-single.zip", {
        "imsmanifest.xml": MANIFEST_12,
        "index.html": page_html("1.2", "資訊安全入門", "sco.js", "media/tone.wav"),
        "sco.js": SCO_JS,
        "media/tone.wav": wav,
    })
    root = "course-2004/"
    write_zip(DIST / "scorm2004-two-units.zip", {
        root + "imsmanifest.xml": MANIFEST_2004,
        root + "unit1/index.html": page_html("2004", "第 1 單元：什麼是個資", "../shared/sco.js", "../shared/tone.wav"),
        root + "第 2 單元/index.html": page_html("2004", "第 2 單元：日常怎麼保護", "../shared/sco.js", None),
        root + "shared/sco.js": SCO_JS,
        root + "shared/tone.wav": wav,
        "__MACOSX/course-2004/._imsmanifest.xml": b"junk",
    })


if __name__ == "__main__":
    sys.exit(main())
