#!/usr/bin/env bash
# Converte os sons originais (assets-src/sounds, todos CC0 — ver CREDITOS.md)
# para MP3 leves em res/raw. Requer ffmpeg.
set -euo pipefail
cd "$(dirname "$0")/.."
SRC=assets-src/sounds
OUT=res/raw
mkdir -p "$OUT"
rm -f "$OUT"/*.wav

# nome_final arquivo_origem [filtros ffmpeg extras]
conv() {
  local name="$1" src="$2"; shift 2
  ffmpeg -v error -y -i "$SRC/$src" -ac 1 -ar 44100 "$@" \
    -codec:a libmp3lame -b:a 80k "$OUT/$name.mp3"
  echo "$name.mp3 <- $src"
}

# Jogador
conv step1 footstep_wood_000.ogg -af "volume=1.6"
conv step2 footstep_wood_001.ogg -af "volume=1.6"
conv step3 footstep_wood_002.ogg -af "volume=1.6"
conv breath ghostbreath.flac -af "atempo=1.25,volume=7dB,afade=t=in:st=0:d=0.15,afade=t=out:st=2.3:d=0.4"
conv heartbeat_slow heartbeat_slow_0.wav -af "volume=0.9"
conv heartbeat_fast heartbeat_fast_0.wav -af "volume=0.9"

# Entidade
conv monsterstep footstep_concrete_000.ogg -af "asetrate=44100*0.62,aresample=44100,volume=2.2"
conv growl silent_beast_growl_2.mp3 -af "volume=0.85"
conv growl_far silent_beast_growl.mp3 -af "volume=0.7,lowpass=f=900"
conv whisper ghostbreath.flac -af "atempo=0.82,volume=5dB,afade=t=in:st=0:d=0.3,afade=t=out:st=3.4:d=0.7"
conv scare horror_effect1_inicio.wav -af "atrim=0:3.6,volume=0.55,afade=t=out:st=2.9:d=0.7"
conv chase horror_effect2_inicio.wav -af "atrim=0:3.0,volume=0.5,afade=t=out:st=2.4:d=0.6"

# Casa / objetos / interface
conv door_open doorOpen_1.ogg
conv door_close doorClose_1.ogg
conv creak creak2.ogg -af "volume=0.8"
conv locked metalLatch.ogg -af "volume=1.2"
conv key_pickup handleCoins.ogg -af "volume=0.9"
conv fuse_pickup metalClick.ogg -af "volume=1.3"
conv note bookFlip1.ogg
conv candle cloth2.ogg -af "volume=1.4"
conv notify question_001.ogg -af "volume=0.9"
conv click click_001.ogg
conv confirm confirmation_001.ogg
conv victory confirmation_002.ogg

# Ambiente em loop: trecho com crossfade nas pontas e volume baixo
# (não pode disparar o microfone real do jogador).
ffmpeg -v error -y -i "$SRC/dark_cavern_trecho.ogg" -ac 1 -ar 44100 \
  -filter_complex "[0:a]atrim=0:28,asetpts=PTS-STARTPTS,lowpass=f=3200,volume=0.34[a];[a]asplit[x][y];[x]atrim=0:26,asetpts=PTS-STARTPTS[main];[y]atrim=26:28,asetpts=PTS-STARTPTS,afade=t=out:st=0:d=2[tail];[main][tail]amix=inputs=2:duration=first:dropout_transition=0,alimiter=limit=0.7[out]" \
  -map "[out]" -codec:a libmp3lame -b:a 64k "$OUT/ambient.mp3"
echo "ambient.mp3 <- dark_cavern_trecho.ogg (loop 26s)"

ls -lh "$OUT"
du -sh "$OUT"
