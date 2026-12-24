package com.davi.naofacabarulho;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;

/**
 * Sons do jogo (MP3 livres/CC0 baixados da internet — ver CREDITOS.md).
 * Volumes moderados e janela de ignorar no microfone: o som do próprio
 * jogo não pode entregar o jogador. Ambiente/coração/respiração são
 * loops baixos e NÃO seguram a janela de ignorar (senão o microfone
 * nunca ouviria o jogador de verdade).
 */
public final class SoundFx {
    private final Context ctx;
    private final SoundPool pool;
    private MediaPlayer menuMusic;
    private boolean menuMusicWanted;
    private final int step1, step2, step3, monsterStep, breath;
    private final int heartbeatSlow, heartbeatFast, growl, growlFar, whisper;
    private final int scare, chase, doorOpen, doorClose, creak, locked;
    private final int keyPickup, fusePickup, note, candle, notify, click;
    private final int confirm, victory, ambient, tvStatic, thunder, rain;
    private int stepIndex;
    private int ambientStream, heartbeatStream, breathStream, tvStream, rainStream;
    private float rainVolume;
    private float masterVolume = 0.85f;
    private boolean muffled;
    private boolean heartbeatFastMode;
    /** Instante até quando o microfone deve ignorar o som do próprio jogo. */
    public volatile long micIgnoreUntilMs;

    public SoundFx(Context ctx) {
        this.ctx = ctx;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        pool = new SoundPool.Builder().setMaxStreams(10).setAudioAttributes(attrs).build();
        step1 = pool.load(ctx, R.raw.step1, 1);
        step2 = pool.load(ctx, R.raw.step2, 1);
        step3 = pool.load(ctx, R.raw.step3, 1);
        monsterStep = pool.load(ctx, R.raw.monsterstep, 1);
        breath = pool.load(ctx, R.raw.breath, 1);
        heartbeatSlow = pool.load(ctx, R.raw.heartbeat_slow, 1);
        heartbeatFast = pool.load(ctx, R.raw.heartbeat_fast, 1);
        growl = pool.load(ctx, R.raw.growl, 1);
        growlFar = pool.load(ctx, R.raw.growl_far, 1);
        whisper = pool.load(ctx, R.raw.whisper, 1);
        scare = pool.load(ctx, R.raw.scare, 1);
        chase = pool.load(ctx, R.raw.chase, 1);
        doorOpen = pool.load(ctx, R.raw.door_open, 1);
        doorClose = pool.load(ctx, R.raw.door_close, 1);
        creak = pool.load(ctx, R.raw.creak, 1);
        locked = pool.load(ctx, R.raw.locked, 1);
        keyPickup = pool.load(ctx, R.raw.key_pickup, 1);
        fusePickup = pool.load(ctx, R.raw.fuse_pickup, 1);
        note = pool.load(ctx, R.raw.note, 1);
        candle = pool.load(ctx, R.raw.candle, 1);
        notify = pool.load(ctx, R.raw.notify, 1);
        click = pool.load(ctx, R.raw.click, 1);
        confirm = pool.load(ctx, R.raw.confirm, 1);
        victory = pool.load(ctx, R.raw.victory, 1);
        ambient = pool.load(ctx, R.raw.ambient, 1);
        tvStatic = pool.load(ctx, R.raw.tvstatic, 1);
        thunder = pool.load(ctx, R.raw.thunder, 1);
        rain = pool.load(ctx, R.raw.rain, 1);
    }

    private void ignoreMic(long ms) {
        if (ms > 0) {
            micIgnoreUntilMs = Math.max(micIgnoreUntilMs,
                    System.currentTimeMillis() + ms);
        }
    }

    /** Volume geral das opcoes (0..1). */
    public void setMasterVolume(float v) {
        masterVolume = Math.max(0f, Math.min(1f, v));
        if (ambientStream != 0) {
            float a = 0.5f * masterVolume * (muffled ? 0.45f : 1f);
            pool.setVolume(ambientStream, a, a);
        }
        if (menuMusic != null) {
            float m = menuMusicVolume();
            try { menuMusic.setVolume(m, m); } catch (IllegalStateException ignored) {}
        }
    }

    /** Trilha macabra do menu: baixa, respeitando o volume das opções. */
    private float menuMusicVolume() { return 0.55f * masterVolume; }

    /**
     * Som macabro do menu (0.5.2): drone grave, caixa de música
     * desafinada, sussurros e trovão distante, sintetizado localmente
     * (res/raw/menu_theme.mp3, loop de 36 s). MediaPlayer em loop —
     * SoundPool não é confiável pra trilha longa nem pra começar
     * antes de carregar. Se o Android segurar o áudio, a Activity
     * chama de novo no primeiro toque.
     */
    public void startMenuMusic() {
        menuMusicWanted = true;
        try {
            if (menuMusic == null) {
                menuMusic = MediaPlayer.create(ctx, R.raw.menu_theme);
                if (menuMusic == null) return;
                menuMusic.setLooping(true);
                menuMusic.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
            }
            float m = menuMusicVolume();
            menuMusic.setVolume(m, m);
            if (!menuMusic.isPlaying()) menuMusic.start();
        } catch (IllegalStateException ignored) {
            // Áudio ainda não liberado: tenta de novo no próximo toque.
        }
    }

    public void stopMenuMusic() {
        menuMusicWanted = false;
        if (menuMusic != null) {
            try {
                if (menuMusic.isPlaying()) menuMusic.pause();
                menuMusic.seekTo(0);
            } catch (IllegalStateException ignored) {}
        }
    }

    public boolean isMenuMusicWanted() { return menuMusicWanted; }

    /** Som abafado enquanto escondido. */
    public void setMuffled(boolean m) {
        muffled = m;
        setMasterVolume(masterVolume);
    }

    private float vol(float v) {
        return v * masterVolume * (muffled ? 0.45f : 1f);
    }

    private int play(int id, float volume, float rate, long ignoreMicMs) {
        if (id == 0) return 0;
        ignoreMic(ignoreMicMs);
        float v = vol(volume);
        return pool.play(id, v, v, 1, 0, rate);
    }

    // ---- jogador ----
    public void step(boolean running) { step(running, false); }

    /** Passo do jogador: agachado e quase inaudivel. */
    public void step(boolean running, boolean crouched) {
        int id = stepIndex == 0 ? step1 : stepIndex == 1 ? step2 : step3;
        stepIndex = (stepIndex + 1) % 3;
        if (crouched) play(id, 0.10f, 0.82f, 120);
        else play(id, running ? 0.42f : 0.26f, running ? 1.18f : 0.96f, 160);
    }

    /** Respiração ofegante em loop; volume 0 desliga. */
    public void setBreathing(float volume) {
        if (volume <= 0.01f) {
            if (breathStream != 0) { pool.stop(breathStream); breathStream = 0; }
            return;
        }
        if (breathStream == 0) {
            breathStream = pool.play(breath, vol(volume), vol(volume), 1, -1, 1f);
        } else {
            pool.setVolume(breathStream, vol(volume), vol(volume));
        }
    }

    /** Coração em loop; rápido na perseguição, volume pela distância. */
    public void setHeartbeat(float volume, boolean fast) {
        if (volume <= 0.01f) {
            if (heartbeatStream != 0) { pool.stop(heartbeatStream); heartbeatStream = 0; }
            return;
        }
        if (heartbeatStream == 0 || fast != heartbeatFastMode) {
            if (heartbeatStream != 0) pool.stop(heartbeatStream);
            heartbeatFastMode = fast;
            heartbeatStream = pool.play(fast ? heartbeatFast : heartbeatSlow,
                    vol(volume), vol(volume), 1, -1, 1f);
        } else {
            pool.setVolume(heartbeatStream, vol(volume), vol(volume));
        }
    }

    // ---- entidade ----
    public void monsterStep(float volume) {
        play(monsterStep, Math.min(0.65f, volume), 0.9f, 140);
    }
    public void growl() { play(growl, 0.55f, 1f, 900); }
    public void growlFar() { play(growlFar, 0.34f, 1f, 900); }
    public void whisper() { play(whisper, 0.34f, 1f, 700); }
    public void chaseSting() { play(chase, 0.55f, 1f, 1100); }
    public void scare() { play(scare, 0.8f, 1f, 1400); }

    // ---- casa / objetos / interface ----
    public void doorOpen() { play(doorOpen, 0.5f, 1f, 650); }
    public void doorClose() { play(doorClose, 0.5f, 1f, 550); }
    public void creak() { play(creak, 0.3f, 1f, 500); }
    public void locked() { play(locked, 0.45f, 1f, 400); }
    public void keyPickup() { play(keyPickup, 0.45f, 1f, 500); }
    public void fusePickup() { play(fusePickup, 0.45f, 1f, 400); }
    public void note() { play(note, 0.4f, 1f, 500); }
    public void candle() { play(candle, 0.4f, 1f, 350); }
    public void notifySound() { play(notify, 0.38f, 1f, 550); }
    public void click() { play(click, 0.4f, 1f, 200); }
    public void confirm() { play(confirm, 0.42f, 1f, 400); }
    public void victory() { play(victory, 0.5f, 1f, 600); }
    public void flashlightClick() { play(click, 0.5f, 1.7f, 220); }
    public void hideSound() { play(doorClose, 0.38f, 0.8f, 500); }
    public void breaker() { play(locked, 0.6f, 0.65f, 450); }
    public void page() { play(note, 0.45f, 1.25f, 450); }
    public void windowClose() { play(creak, 0.42f, 1.3f, 550); }
    public void toyPickup() { play(confirm, 0.4f, 1.55f, 400); }
    public void batteryPickup() { play(fusePickup, 0.45f, 1.3f, 400); }
    public void canClank(float volume) { play(fusePickup, Math.min(0.7f, volume), 1.85f, 500); }
    public void sonarScream() { play(growl, 0.65f, 0.58f, 1300); }
    /** Barulho de outro jogador para o monstro cego: volume + pan L/R. */
    public void positionalNoise(float volume, float pan) {
        float v = vol(Math.max(0f, Math.min(0.8f, volume)));
        float l = v * (pan < 0 ? 1f : 1f - pan * 0.75f);
        float r = v * (pan > 0 ? 1f : 1f + pan * 0.75f);
        ignoreMic(350);
        pool.play(step2, l, r, 1, 0, 0.92f);
    }

    /** Chiado da TV ligada (tarefa), volume pela distancia. */
    public void setTvStatic(float volume) {
        if (volume <= 0.01f) {
            if (tvStream != 0) { pool.stop(tvStream); tvStream = 0; }
            return;
        }
        if (tvStream == 0) {
            tvStream = pool.play(tvStatic, vol(volume), vol(volume), 1, -1, 1f);
            ignoreMic(1200);
        } else {
            pool.setVolume(tvStream, vol(volume), vol(volume));
        }
    }

    /** Trovao (CC0): alto, mas a janela de ignorar cobre o estrondo
     *  inteiro pra nao entregar o jogador pelo som do proprio jogo. */
    public void thunder() { play(thunder, 0.85f, 1f, 4200); }

    /** Sussurro ao contrario (amostra invertida no tom, bem baixinho). */
    public void whisperReverse() { play(whisper, 0.22f, 0.55f, 900); }

    /** Chuva em loop: mais alta no quintal, abafada dentro de casa.
     *  Loop baixo nao segura a janela de ignorar do microfone. */
    public void setRain(float volume) {
        rainVolume = volume;
        if (volume <= 0.01f) {
            if (rainStream != 0) { pool.stop(rainStream); rainStream = 0; }
            return;
        }
        float v = vol(volume);
        if (rainStream == 0) {
            rainStream = pool.play(rain, v, v, 1, -1, 1f);
        } else {
            pool.setVolume(rainStream, v, v);
        }
    }

    // ---- ambiente ----
    public void startAmbient() {
        if (ambientStream == 0) {
            float a = vol(0.5f);
            ambientStream = pool.play(ambient, a, a, 1, -1, 1f);
        }
    }

    public void stopLoops() {
        stopMenuMusic();
        if (ambientStream != 0) { pool.stop(ambientStream); ambientStream = 0; }
        setRain(0);
        setTvStatic(0);
        setHeartbeat(0, false);
        setBreathing(0);
    }

    public void release() {
        stopLoops();
        if (menuMusic != null) { menuMusic.release(); menuMusic = null; }
        pool.release();
    }
}
