#!/usr/bin/env bash
# Publica uma versão nova da app:
#   1. sobe tutVersionCode (e tutVersionName, se indicado) em gradle.properties
#   2. compila o APK
#   3. prepara em build/dist/ o APK, os horários e version.json (que a app consulta para se atualizar)
#   4. se DIST_REPO apontar para um clone do repositório de distribuição (nelsonma/tut-modo-rota), copia para lá
# Depois: commit e push no repositório de distribuição (ramo main) e de gradle.properties neste.
# A pasta dist/ deste repositório está congelada na versão-ponte 2.8 (para quem ainda tem a 2.7.1 ou anterior).
#
# Uso: [DIST_REPO=/caminho/tut-modo-rota] tools/publish_apk.sh "Notas desta versão" [versionName]
set -euo pipefail
cd "$(dirname "$0")/.."
NOTES="${1:-Melhorias e correções}"
BASE="${DIST_BASE:-https://raw.githubusercontent.com/nelsonma/tut-modo-rota/main}"
OUT="build/dist"

code=$(grep '^tutVersionCode=' gradle.properties | cut -d= -f2)
code=$((code + 1))
sed -i "s/^tutVersionCode=.*/tutVersionCode=$code/" gradle.properties
if [ -n "${2:-}" ]; then sed -i "s/^tutVersionName=.*/tutVersionName=$2/" gradle.properties; fi
name=$(grep '^tutVersionName=' gradle.properties | cut -d= -f2)

./gradlew -q :core:test :app:testDebugUnitTest :app:assembleDebug
mkdir -p "$OUT"
cp app/build/outputs/apk/debug/app-debug.apk "$OUT/TUT-Modo-Rota.apk"
cp app/src/main/assets/tut_data.json "$OUT/tut_data.json"
python3 - "$code" "$name" "$NOTES" "$BASE" "$OUT" <<'PY'
import json, sys
code, name, notes, base, out = sys.argv[1:]
data_version = json.load(open(f"{out}/tut_data.json"))["version"]
json.dump({"versionCode": int(code), "versionName": name, "apkUrl": f"{base}/TUT-Modo-Rota.apk",
           "notes": notes, "dataVersion": data_version, "dataUrl": f"{base}/tut_data.json"},
          open(f"{out}/version.json", "w"), ensure_ascii=False, indent=1)
PY
if [ -n "${DIST_REPO:-}" ]; then
  cp "$OUT/TUT-Modo-Rota.apk" "$OUT/tut_data.json" "$OUT/version.json" "$DIST_REPO/"
  echo "Versão $name ($code) copiada para $DIST_REPO. Faça commit e push lá, e de gradle.properties aqui."
else
  echo "Versão $name ($code) pronta em $OUT/. Copie para o repositório de distribuição e faça push."
fi
