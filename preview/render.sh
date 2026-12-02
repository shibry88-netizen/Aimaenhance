#!/bin/bash
# 渲染 HUD 预览图。用法: bash render.sh [版本号]
set -e
R=/opt/aima/hudpreview
cd $R
rm -rf mod out sources.txt
mkdir -p mod/com/aima/enhance out
cp /opt/aima/app/src/com/aima/enhance/HudView.java mod/com/aima/enhance/
cp /opt/aima/app/src/com/aima/enhance/DataHub.java mod/com/aima/enhance/
find shim mod . -maxdepth 1 -name '*.java' > sources.txt
find shim mod -name '*.java' >> sources.txt
javac -encoding UTF-8 -nowarn -d out @sources.txt 2>&1 | grep -v "^注:" || true
[ -f out/HudPreview.class ] || { echo "编译失败"; exit 1; }
java -Dfile.encoding=UTF-8 -cp out HudPreview demo /opt/aima/hud-demo.png 1024 400
java -Dfile.encoding=UTF-8 -cp out HudPreview demo /opt/aima/hud-demo-2x.png 2048 800
java -Dfile.encoding=UTF-8 -cp out HudPreview player /opt/aima/hud-player-2x.png 2048 800
java -Dfile.encoding=UTF-8 -cp out HudPreview player-empty /opt/aima/hud-player-empty.png 1024 400
java -Dfile.encoding=UTF-8 -cp out HudPreview live /opt/aima/hud-live.png 1024 400
java -Dfile.encoding=UTF-8 -cp out HudPreview live /opt/aima/hud-live-2x.png 2048 800
ls -l /opt/aima/hud-*.png
echo RENDER_OK
