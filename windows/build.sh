#!/bin/bash
# Compila RetroPlay.exe partendo dalla versione web (../web).
# Requisiti: Node.js e "npm i -g @neutralinojs/neu".
set -e
cd "$(dirname "$0")"
[ -d bin ] || neu update
cp ../web/index.html ../web/metal.jpg ../web/alu.jpg resources/
python3 - <<'PY'
import re
p='resources/index.html'; s=open(p).read()
s=s.replace('<link rel="manifest" href="manifest.json">\n','')
s=re.sub(r'<link rel="preconnect"[^>]*>\n','',s)
s=re.sub(r'<link href="https://fonts.googleapis.com[^>]*>\n','',s)
font=''.join(f"@font-face{{font-family:Rubik;font-weight:{w};font-style:normal;font-display:swap;src:url(fonts/rubik-latin-{w}-normal.woff2) format('woff2')}}\n  " for w in (400,500,600))
s=s.replace('<style>\n','<style>\n  '+font,1)
s=s.replace('<script>\n(() => {','<script src="neutralino.js"></script>\n<script>\n(() => {',1)
open(p,'w').write(s)
PY
rm -rf dist
neu build --release --embed-resources
mkdir -p out && cp dist/RetroPlay/RetroPlay-win_x64.exe out/RetroPlay.exe
echo "Fatto: windows/out/RetroPlay.exe"
