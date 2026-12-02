#!/bin/bash
# HUD 渲染图的自动检查（模型之眼用不了时的替代方案）
#
# 用法: bash check.sh [图片路径] [期望出现的文字...]
# 例:   bash check.sh /opt/aima/hud-live-2x.png "淮河路" "右转进入解放路" "5.1km"
#
# 依赖: tesseract-ocr tesseract-ocr-chi-sim imagemagick
IMG="${1:-/opt/aima/hud-live-2x.png}"
shift 2>/dev/null || true

echo "=========== 1. OCR 原文（直接识别）==========="
tesseract "$IMG" stdout -l chi_sim+eng 2>/dev/null | grep -v '^\s*$'

echo
echo "=========== 2. OCR 原文（预处理：灰度反转+放大+拉对比）==========="
convert "$IMG" -colorspace Gray -negate -resize 250% -level 15%,85% /tmp/_ocr_pre.png
tesseract /tmp/_ocr_pre.png stdout -l chi_sim+eng 2>/dev/null | grep -v '^\s*$'

echo
echo "=========== 3. 关键文字命中检查 ==========="
TXT=$( { tesseract "$IMG" stdout -l chi_sim+eng 2>/dev/null; \
         tesseract /tmp/_ocr_pre.png stdout -l chi_sim+eng 2>/dev/null; } | tr -d ' \n')
if [ $# -eq 0 ]; then
  echo "（没给期望文字，跳过。用法: bash check.sh 图片 \"文字1\" \"文字2\"）"
else
  for w in "$@"; do
    if echo "$TXT" | grep -qF "$(echo "$w" | tr -d ' ')"; then
      echo "  ✅ 命中  $w"
    else
      echo "  ❌ 缺失  $w      ← 说明被裁断/没画出来/OCR 读不出"
    fi
  done
fi

echo
echo "=========== 4. 客观像素指标 ==========="
python3 - "$IMG" <<'PY'
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert('RGB')
W, H = im.size
px = im.load()
k = W / 1024.0
def region(l, t, r, b):
    l,t,r,b = int(l*k), int(t*k), int(r*k), int(b*k)
    n = 0; bright = 0; tot = 0
    for y in range(t, b, 2):
        for x in range(l, r, 2):
            R,G,B = px[x,y]; tot += 1
            lum = 0.299*R + 0.587*G + 0.114*B
            if lum > 40: n += 1
            if lum > 150: bright += 1
    return tot, n, bright
zones = {
    '顶部条':      (256, 0, 768, 108),
    '右上电量':    (820, 0, 1014, 108),
    '左侧歌词':    (10, 117, 220, 315),
    '右侧通知':    (805, 117, 1014, 315),
    '中间地图':    (205, 112, 815, 318),
    '底部气泡':    (10, 326, 1014, 400),
}
print('%-10s %8s %8s %8s' % ('区域', '采样', '有内容%', '高亮%'))
for name, (l,t,r,b) in zones.items():
    tot, n, br = region(l,t,r,b)
    if tot == 0: continue
    print('%-10s %8d %7.1f%% %7.1f%%' % (name, tot, 100.0*n/tot, 100.0*br/tot))
PY
echo
echo "（区域定义写在 check.sh 里，按需改）"
