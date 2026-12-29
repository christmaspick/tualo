#!/bin/bash
# Linux x64, JDK 17, ImageMagick, zip, unzip, curl
set -euo pipefail
cd "$(dirname "$0")"
src=$(realpath ../app/src/main/java/com/example/xvideodownloader)
cache=${CACHE:-"$PWD/build"}
mkdir -p "$cache"
cp *.kt *.xml README.md "$cache/"
convert -background none tualo-icon.png -resize 256x256 "$cache/icon.png"
cd "$cache"
get(){
  if [[ ! -s $2 ]];then curl -fLsS --retry 2 "$1" -o "$2.tmp"; mv "$2.tmp" "$2";fi
  if [[ -n ${3:-} ]];then echo "$3  $2"|sha256sum -c -;fi
}
out=Tualo
mkdir -p "$out/lib" compiler
maven(){
  local name=${2##*/}
  get "https://repo.maven.apache.org/maven2/$2.jar" "$1/$name.jar"
}
for dep in org/jetbrains/kotlin/kotlin-compiler-embeddable/2.2.10/kotlin-compiler-embeddable-2.2.10 org/jetbrains/kotlin/kotlin-script-runtime/2.2.10/kotlin-script-runtime-2.2.10 org/jetbrains/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10 org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.0/kotlinx-coroutines-core-jvm-1.8.0 org/jetbrains/annotations/13.0/annotations-13.0; do maven compiler "$dep";done
for dep in org/jetbrains/kotlin/kotlin-stdlib/2.2.10/kotlin-stdlib-2.2.10 org/json/json/20240303/json-20240303 org/jsoup/jsoup/1.18.3/jsoup-1.18.3 com/formdev/flatlaf/3.6.1/flatlaf-3.6.1; do maven "$out/lib" "$dep";done
sed 's/android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP)/java.util.Base64.getEncoder().encodeToString(image)/' "$src/SearchClient.kt" >SearchClient.kt
libs=$(echo "$out"/lib/*.jar|tr ' ' :)
java -cp "compiler/*:$libs" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$libs" -d "$out/app.jar" "$src"/{KeywordSearch,MoreEngines,Relevance,SearchResults}.kt SearchClient.kt Desktop.kt
cp icon.png "$out/"
if [[ ${1:-} == test ]];then exit;fi
get 'https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jre_x64_windows_hotspot_17.0.21.1_2.zip' jre.zip 739d8f2fd286dc2736d55cc8c9260980baefd275ad48cda242335bb0f08e0795
if [[ ! -d $out/runtime ]];then unzip -qo jre.zip; mv jdk-*-jre "$out/runtime";fi
get https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.12/yt-dlp.exe yt-dlp.exe 4ecf269cf8d492df9a1e5c8b52658a2b531bb18cb7739045229707fa3d8c76b6
cp yt-dlp.exe "$out/"
get https://github.com/GyanD/codexffmpeg/releases/download/9.1/ffmpeg-9.1-essentials_build.zip ff.zip b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd
unzip -joq ff.zip '*/bin/ffmpeg.exe' '*/bin/ffprobe.exe' '*/LICENSE*' -d "$out/"
if [[ ! -d launch ]];then
 get https://repo.maven.apache.org/maven2/net/sf/launch4j/launch4j/3.50/launch4j-3.50-workdir-linux64.jar launch.jar
 unzip -qo launch.jar; mv launch4j-3.50-workdir-linux64 launch;chmod +x launch/bin/*
fi
for dep in net/sf/launch4j/launch4j/3.50/launch4j-3.50 com/thoughtworks/xstream/xstream/1.4.21/xstream-1.4.21 commons-beanutils/commons-beanutils/1.9.4/commons-beanutils-1.9.4 commons-logging/commons-logging/1.2/commons-logging-1.2 xpp3/xpp3/1.1.4c/xpp3-1.1.4c;do maven launch "$dep";done
convert icon.png -define icon:auto-resize=256,128,64,48,32,16 icon.ico
java -Djava.awt.headless=true -cp 'launch/*' net.sf.launch4j.Main launcher.xml
cp launch/head/LICENSE.txt "$out/launch4j-license.txt"
get https://raw.githubusercontent.com/yt-dlp/yt-dlp/2026.12.12/LICENSE "$out/yt-dlp-license.txt"
get https://www.apache.org/licenses/LICENSE-2.0.txt "$out/apache-license.txt"
get https://raw.githubusercontent.com/jhy/jsoup/jsoup-1.18.3/LICENSE "$out/jsoup-license.txt"
get https://raw.githubusercontent.com/stleary/JSON-java/20240303/LICENSE "$out/json-license.txt"
cp README.md "$out/README.txt"
gzip -nf "$out"/ffmpeg.exe "$out"/ffprobe.exe
zip -q -r -1 tualo-windows-x64-1.0.0.zip "$out"
sha256sum tualo-windows-x64-1.0.0.zip
