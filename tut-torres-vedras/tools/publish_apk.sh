#!/usr/bin/env bash
# Publica uma versão nova da app:
#   1. sobe tutVersionCode (e tutVersionName, se indicado) em gradle.properties
#   2. compila o APK
#   3. copia para dist/ o APK, os horários e version.json (que a app consulta para se atualizar)
# Depois é só fazer commit e push de dist/ e gradle.properties.
#
# Uso: tools/publish_apk.sh "Notas desta versão" [versionName]
set -euo pipefail
cd "$(dirname "$0")/.."
NOTES="${1:-Melhorias e correções}"
BASE="https://raw.githubusercontent.com/nelsonma/aiml/claude/torres-vedras-transport-app-hkxf9y/tut-torres-vedras/dist"

code=$(grep '^tutVersionCode=' gradle.properties | cut -d= -f2)
code=$((code + 1))
sed -i "s/^tutVersionCode=.*/tutVersionCode=$code/" gradle.properties
if [ -n "${2:-}" ]; then sed -i "s/^tutVersionName=.*/tutVersionName=$2/" gradle.properties; fi
name=$(grep '^tutVersionName=' gradle.properties | cut -d= -f2)

./gradlew -q :core:test :app:assembleDebug
mkdir -p dist
cp app/build/outputs/apk/debug/app-debug.apk dist/TUT-Modo-Rota.apk
cp app/src/main/assets/tut_data.json dist/tut_data.json
python3 - "$code" "$name" "$NOTES" "$BASE" <<'PY'
import json, sys
code, name, notes, base = sys.argv[1:]
data_version = json.load(open("dist/tut_data.json"))["version"]
json.dump({"versionCode": int(code), "versionName": name, "apkUrl": f"{base}/TUT-Modo-Rota.apk",
           "notes": notes, "dataVersion": data_version, "dataUrl": f"{base}/tut_data.json"},
          open("dist/version.json", "w"), ensure_ascii=False, indent=1)
PY
echo "Versão $name ($code) pronta em dist/. Faça commit e push de dist/ e gradle.properties."
