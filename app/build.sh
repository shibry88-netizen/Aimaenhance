#!/bin/bash
# AimaEnhance · 主题仪表版 —— 完全自包含构建脚本
# 沙盒会重置：工具链、依赖、工程文件缺什么补什么
# 相比原版：新增 Kotlin 主题包编译（kt-src/）+ kotlin-stdlib 合并入 dex
set -e
cd "$(dirname "$0")"
mkdir -p res/values META-INF/xposed

ANDROID_JAR=/tmp/android33/android-13/android.jar
API_JAR=/tmp/apiaar/classes.jar
R8_JAR=/tmp/r8.jar
KOTLINC=/tmp/kotlinc/bin/kotlinc
STDLIB_JAR=/tmp/kotlinc/lib/kotlin-stdlib.jar
OUT_APK=AimaEnhance-theme-1.2.apk

echo "== 0a. 工具链 =="
if ! command -v javac >/dev/null 2>&1; then
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq default-jdk-headless aapt zipalign apksigner
fi
for t in javac aapt zipalign apksigner; do command -v $t >/dev/null || { echo "缺少 $t"; exit 1; }; done

echo "== 0b. 依赖 =="
if [ ! -f "$ANDROID_JAR" ]; then
  mkdir -p /tmp/plat33
  curl -sL --retry 2 -o /tmp/plat33.zip https://dl.google.com/android/repository/platform-33_r02.zip
  unzip -o -q /tmp/plat33.zip "android-*/android.jar" -d /tmp/plat33
  ANDROID_JAR=$(find /tmp/plat33 -name android.jar | head -1)
fi
[ -f "$R8_JAR" ] || curl -sL --retry 2 -o "$R8_JAR" https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.23/r8-9.5.23.jar
if [ ! -f "$API_JAR" ]; then
  curl -sL --retry 2 -o /tmp/api.aar https://repo1.maven.org/maven2/io/github/libxposed/api/102.0.0/api-102.0.0.aar
  unzip -o -q /tmp/api.aar -d /tmp/apiaar
fi
for f in "$ANDROID_JAR" "$API_JAR" "$R8_JAR"; do [ -f "$f" ] || { echo "缺少 $f"; exit 1; }; done

echo "== 0c. Kotlin 编译器（主题包需要）=="
if [ ! -x "$KOTLINC" ]; then
  curl -sL --retry 2 -o /tmp/kotlin.zip https://github.com/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip
  unzip -o -q /tmp/kotlin.zip -d /tmp
fi
[ -x "$KOTLINC" ] || { echo "缺少 kotlinc"; exit 1; }
[ -f "$STDLIB_JAR" ] || { echo "缺少 kotlin-stdlib.jar"; exit 1; }

echo "== 0d. 工程文件 =="
if [ ! -f res/values/strings.xml ]; then
cat > res/values/strings.xml <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">AimaEnhance</string>
    <string name="module_desc">爱玛 S360 主题仪表 · LSPosed 模块</string>
</resources>
XML
fi
[ -f META-INF/xposed/module.prop ] || printf 'minApiVersion=102\ntargetApiVersion=102\nstaticScope=true\n' > META-INF/xposed/module.prop
[ -f META-INF/xposed/java_init.list ] || printf 'com.aima.enhance.AimaModule\n' > META-INF/xposed/java_init.list
[ -f META-INF/xposed/scope.list ] || printf 'com.adb.useroperation\n' > META-INF/xposed/scope.list

echo "== 1. 编译 Kotlin 主题包（kt-src -> out）=="
rm -rf out dexout classes.jar merged
mkdir -p out dexout
find kt-src -name '*.kt' > kt-sources.txt
"$KOTLINC" -jvm-target 1.8 -cp "$ANDROID_JAR" @kt-sources.txt -d out
echo "   Kotlin class 数: $(find out -name '*.class' | wc -l)"

echo "== 2. 编译 Java（src -> out，classpath 含 Kotlin 产物）=="
find src -name '*.java' > sources.txt
javac -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$ANDROID_JAR" -cp "$API_JAR:out:$STDLIB_JAR" -d out @sources.txt
echo "   总 class 数: $(find out -name '*.class' | wc -l)"

echo "== 3. 合并 class + kotlin-stdlib -> classes.jar =="
mkdir -p merged
cd merged && jar xf "$STDLIB_JAR" && cd ..
cp -r out/* merged/
jar cf classes.jar -C merged .
echo "   merged class 数: $(find merged -name '*.class' | wc -l)"

echo "== 4. dex =="
java -cp "$R8_JAR" com.android.tools.r8.D8 \
  --min-api 26 --lib "$ANDROID_JAR" --classpath "$API_JAR" \
  --output dexout classes.jar
ls -l dexout/

echo "== 5. aapt =="
aapt package -f -M AndroidManifest.xml -S res -I "$ANDROID_JAR" -F app-unsigned.apk \
  --min-sdk-version 26 --target-sdk-version 33

echo "== 6. 注入 =="
python3 - <<'PY'
import zipfile
apk = 'app-unsigned.apk'
items = [
    ('dexout/classes.dex', 'classes.dex'),
    ('META-INF/xposed/java_init.list', 'META-INF/xposed/java_init.list'),
    ('META-INF/xposed/module.prop', 'META-INF/xposed/module.prop'),
    ('META-INF/xposed/scope.list', 'META-INF/xposed/scope.list'),
]
z = zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED)
for p, arc in items:
    z.write(p, arc)
z.close()
print('  added:', ', '.join(a for _, a in items))
PY

echo "== 7. 签名 =="
# 签名密钥必须固定：同一把 key 才能覆盖升级，换 key 就得卸载重装（丢 LSPosed 配置）。
# 仓库不存放私钥，构建前把 aima.keystore 放到本目录，或用 AIMA_KS_B64 传进来。
if [ ! -f aima.keystore ]; then
  if [ -n "$AIMA_KS_B64" ]; then
    printf '%s' "$AIMA_KS_B64" | base64 -d > aima.keystore
    echo "   已从 AIMA_KS_B64 还原签名密钥"
  else
    echo "!! 缺少 app/aima.keystore —— 拒绝自动生成"
    echo "   自动生成会让每次构建签名都不同，旧版无法覆盖升级。"
    echo "   做法：把 aima.keystore 放到 app/ 下，或 export AIMA_KS_B64=\$(base64 -w0 aima.keystore)"
    exit 1
  fi
fi
zipalign -f -p 4 app-unsigned.apk app-aligned.apk
apksigner sign --ks aima.keystore --ks-pass pass:aima123456 --key-pass pass:aima123456 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT_APK" app-aligned.apk

echo "== 8. 校验 =="
apksigner verify --verbose "$OUT_APK" | head -8
aapt dump badging "$OUT_APK" | head -3
ls -l "$OUT_APK"
echo "== 完成：$OUT_APK =="
