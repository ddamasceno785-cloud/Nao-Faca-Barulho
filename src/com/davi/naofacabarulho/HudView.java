package com.davi.naofacabarulho;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashMap;
import java.util.Map;

/**
 * HUD + controles padrão dos jogos mobile atuais:
 * joystick = círculo branco gigante translúcido com bolinha branca no
 * meio (acompanha o polegar e volta ao centro), botões circulares
 * brancos translúcidos (USAR, CORRER segurando, pausa).
 * Multitoque de verdade: cada dedo tem seu papel por pointerId.
 */
public final class HudView extends View {
    public interface Callback {
        void onPauseToggle();
        void onMenu();
    }

    private final GameView game;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Callback callback;
    private final Map<Integer, String> pointers = new HashMap<>();
    private int joyPointer = -1, lookPointer = -1, runPointer = -1;
    private float joyKnobX = -1, joyKnobY = -1;
    private float lastLookX, lastLookY;
    private RadialGradient vignette;
    private int vignetteW, vignetteH;

    public HudView(Context ctx, GameView game) {
        super(ctx);
        this.game = game;
    }

    public void setCallback(Callback cb) { callback = cb; }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    // ---- geometria dos controles ----
    private float joyRadius() { return dp(74); }
    private float joyCenterX() { return dp(104); }
    private float joyCenterY() { return getHeight() - dp(104); }
    private float interactCx() { return getWidth() - dp(78); }
    private float interactCy() { return getHeight() - dp(82); }
    private float interactR() { return dp(46); }
    private float runCx() { return getWidth() - dp(178); }
    private float runCy() { return getHeight() - dp(62); }
    private float runR() { return dp(38); }
    private float crouchCx() { return getWidth() - dp(188); }
    private float crouchCy() { return getHeight() - dp(150); }
    private float crouchR() { return dp(34); }
    private float flashCx() { return getWidth() - dp(82); }
    private float flashCy() { return getHeight() - dp(192); }
    private float flashR() { return dp(34); }
    private float pauseCx() { return getWidth() - dp(38); }
    private float pauseCy() { return dp(38); }
    private float pauseR() { return dp(27); }

    private static boolean inCircle(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    private RectF resumeBtn() {
        float w = dp(220), h = dp(54);
        return new RectF(getWidth() / 2f - w / 2, getHeight() / 2f - h - dp(10),
                getWidth() / 2f + w / 2, getHeight() / 2f - dp(10));
    }

    private RectF menuBtn() {
        float w = dp(220), h = dp(54);
        return new RectF(getWidth() / 2f - w / 2, getHeight() / 2f + dp(10),
                getWidth() / 2f + w / 2, getHeight() / 2f + dp(10) + h);
    }

    private void updateJoystick(float x, float y) {
        float dx = x - joyCenterX(), dy = y - joyCenterY();
        float[] knob = Logic.joystickKnob(dx, dy, joyRadius());
        joyKnobX = joyCenterX() + knob[0];
        joyKnobY = joyCenterY() + knob[1];
        float[] v = Logic.joystickVector(dx, dy, joyRadius());
        game.joyX = v[0];
        game.joyY = v[1];
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int index = e.getActionIndex();
        int id = e.getPointerId(index);
        float x = e.getX(index), y = e.getY(index);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (game.paused) {
                    if (resumeBtn().contains(x, y) && callback != null) callback.onPauseToggle();
                    else if (menuBtn().contains(x, y) && callback != null) callback.onMenu();
                    return true;
                }
                if (inCircle(x, y, pauseCx(), pauseCy(), pauseR() + dp(8))) {
                    if (callback != null) callback.onPauseToggle();
                    pointers.put(id, "pause");
                } else if (inCircle(x, y, interactCx(), interactCy(), interactR() + dp(6))) {
                    game.queueInteract();
                    pointers.put(id, "interact");
                } else if (inCircle(x, y, crouchCx(), crouchCy(), crouchR() + dp(6))) {
                    game.queueCrouchToggle();
                    pointers.put(id, "crouch");
                } else if (inCircle(x, y, flashCx(), flashCy(), flashR() + dp(6))) {
                    game.queueFlashlightToggle();
                    pointers.put(id, "flash");
                } else if (inCircle(x, y, runCx(), runCy(), runR() + dp(6))) {
                    runPointer = id;
                    game.runHeld = true;
                    pointers.put(id, "run");
                } else if (x < getWidth() * 0.45f && y > getHeight() * 0.32f
                        && joyPointer == -1) {
                    joyPointer = id;
                    updateJoystick(x, y);
                    pointers.put(id, "joy");
                } else if (lookPointer == -1) {
                    lookPointer = id;
                    lastLookX = x; lastLookY = y;
                    pointers.put(id, "look");
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int pid = e.getPointerId(i);
                    String role = pointers.get(pid);
                    if (role == null) continue;
                    float px = e.getX(i), py = e.getY(i);
                    if (role.equals("joy") && pid == joyPointer) {
                        updateJoystick(px, py);
                    } else if (role.equals("look") && pid == lookPointer) {
                        game.addLook(px - lastLookX, py - lastLookY);
                        lastLookX = px; lastLookY = py;
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL: {
                String role = pointers.remove(id);
                if (role != null) {
                    if (role.equals("joy")) {
                        joyPointer = -1;
                        game.joyX = 0; game.joyY = 0;
                        joyKnobX = joyKnobY = -1; // bolinha volta ao centro
                    } else if (role.equals("look")) {
                        lookPointer = -1;
                    } else if (role.equals("run")) {
                        runPointer = -1;
                        game.runHeld = false;
                    }
                }
                if (action == MotionEvent.ACTION_CANCEL) {
                    pointers.clear();
                    joyPointer = lookPointer = runPointer = -1;
                    joyKnobX = joyKnobY = -1;
                    game.joyX = 0; game.joyY = 0; game.runHeld = false;
                }
                break;
            }
            default:
                break;
        }
        invalidate();
        return true;
    }

    // ---- desenho ----
    private void text(Canvas c, String s, float x, float y, float sizeSp,
                      int color, Paint.Align align, boolean bold) {
        paint.setTextSize(dp(sizeSp));
        paint.setTextAlign(align);
        paint.setColor(color);
        paint.setFakeBoldText(bold);
        paint.setShadowLayer(dp(2), 0, dp(1), Color.BLACK);
        c.drawText(s, x, y, paint);
        paint.setShadowLayer(0, 0, 0, 0);
    }

    private void wrapText(Canvas c, String s, float x, float y, float maxW,
                          float sizeSp, int color) {
        paint.setTextSize(dp(sizeSp));
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(color);
        paint.setFakeBoldText(false);
        float lineH = dp(sizeSp) * 1.25f;
        for (String paragraph : s.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String w : paragraph.split(" ")) {
                String trial = line.length() == 0 ? w : line + " " + w;
                if (paint.measureText(trial) > maxW && line.length() > 0) {
                    paint.setShadowLayer(dp(2), 0, dp(1), Color.BLACK);
                    c.drawText(line.toString(), x, y, paint);
                    paint.setShadowLayer(0, 0, 0, 0);
                    y += lineH;
                    line = new StringBuilder(w);
                } else {
                    line = new StringBuilder(trial);
                }
            }
            paint.setShadowLayer(dp(2), 0, dp(1), Color.BLACK);
            c.drawText(line.toString(), x, y, paint);
            paint.setShadowLayer(0, 0, 0, 0);
            y += lineH;
        }
    }

    private void drawCircleButton(Canvas c, float cx, float cy, float r,
                                  String label, boolean active) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(active ? 120 : 42, 255, 255, 255));
        c.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(Color.argb(active ? 235 : 175, 255, 255, 255));
        c.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL);
        float size = label.length() > 5 ? 12 : 15;
        text(c, label, cx, cy + dp(size * 0.36f), size, Color.WHITE,
                Paint.Align.CENTER, true);
    }

    private void drawButton(Canvas c, RectF r, String label, boolean active) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(active ? 120 : 48, 255, 255, 255));
        float radius = Math.min(r.width(), r.height()) / 2f;
        c.drawRoundRect(r, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(Color.argb(190, 255, 255, 255));
        c.drawRoundRect(r, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        float size = label.length() > 10 ? 13 : 15;
        text(c, label, r.centerX(), r.centerY() + dp(size * 0.36f), size,
                Color.WHITE, Paint.Align.CENTER, true);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (game.state == GameView.State.IDLE
                || game.state == GameView.State.WIN) {
            return;
        }
        if (game.state == GameView.State.CAUGHT) {
            // Jumpscare: flash vermelho + tremida visual sobre o rosto dele.
            int a = (int) (170 * Math.max(0f, Math.min(1f, game.scareFlash)));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(a, 160, 10, 8));
            c.drawRect(0, 0, getWidth(), getHeight(), paint);
            text(c, "ELE PEGOU VOCÊ", getWidth() / 2f, getHeight() - dp(36), 22,
                    Color.rgb(255, 80, 70), Paint.Align.CENTER, true);
            postInvalidateDelayed(33);
            return;
        }
        int w = getWidth(), h = getHeight();

        // Vinheta escura nas bordas (clima + foco no centro).
        if (vignette == null || vignetteW != w || vignetteH != h) {
            vignetteW = w; vignetteH = h;
            vignette = new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.72f,
                    new int[]{Color.TRANSPARENT, Color.TRANSPARENT,
                            Color.argb(165, 0, 0, 0)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(vignette);
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        // Perseguição: borda vermelha pulsante.
        if (game.monsterMode == GameView.MonsterMode.CHASE) {
            int alpha = 90 + (int) (60 * Math.sin(System.currentTimeMillis() / 180.0));
            paint.setColor(Color.argb(alpha, 200, 30, 25));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(46));
            c.drawRect(0, 0, w, h, paint);
            paint.setStyle(Paint.Style.FILL);
            text(c, "ELE ESTÁ VINDO", w / 2f, dp(34), 17, Color.rgb(255, 90, 80),
                    Paint.Align.CENTER, true);
        }

        // Status (canto superior esquerdo) + cronômetro.
        float tx = dp(16), ty = dp(28);
        paint.setColor(Color.argb(150, 0, 0, 0));
        c.drawRoundRect(new RectF(dp(8), dp(8), dp(330), dp(96)), dp(12), dp(12), paint);
        text(c, "⏱ " + Logic.formatTime(game.timeSec), tx, ty, 16,
                Color.WHITE, Paint.Align.LEFT, true);
        if (!game.micMode) {
            text(c, "sem microfone", tx + dp(96), ty, 12,
                    Color.rgb(255, 200, 120), Paint.Align.LEFT, false);
        }
        if (game.showFps) {
            text(c, game.fpsNow + " FPS", tx + dp(250), ty, 12,
                    Color.rgb(150, 235, 170), Paint.Align.LEFT, true);
        }
        if (!game.roleLabel.isEmpty()) {
            text(c, game.roleLabel, tx + dp(210), ty + dp(24), 12,
                    Color.rgb(255, 180, 150), Paint.Align.LEFT, true);
        }
        text(c, (game.hasKey ? "🔑" : "⚪") + " Chave", tx, ty + dp(24), 14,
                Color.WHITE, Paint.Align.LEFT, false);
        text(c, "Tarefas " + game.tasksDone + "/" + game.tasksTotal, tx + dp(120), ty + dp(24), 14,
                game.tasksDone >= game.tasksTotal ? Color.rgb(140, 235, 160) : Color.WHITE,
                Paint.Align.LEFT, false);
        text(c, game.taskText, tx, ty + dp(46), 13, Color.rgb(255, 220, 150),
                Paint.Align.LEFT, false);
        if (game.taskProgress >= 0) {
            RectF bar = new RectF(tx, ty + dp(54), tx + dp(290), ty + dp(64));
            paint.setColor(Color.argb(160, 0, 0, 0));
            c.drawRoundRect(bar, dp(5), dp(5), paint);
            RectF fill = new RectF(bar.left, bar.top,
                    bar.left + bar.width() * (float) Logic.clamp(game.taskProgress, 0, 1),
                    bar.bottom);
            paint.setColor(Color.rgb(120, 220, 140));
            c.drawRoundRect(fill, dp(5), dp(5), paint);
        }

        // Medidor de barulho (centro inferior, sem cobrir os controles).
        float meterW = Math.min(dp(300), w * 0.34f);
        float meterX = w / 2f - meterW / 2f;
        float meterY = h - dp(58);
        paint.setColor(Color.argb(150, 0, 0, 0));
        c.drawRoundRect(new RectF(meterX - dp(8), meterY - dp(22),
                meterX + meterW + dp(8), meterY + dp(34)), dp(12), dp(12), paint);
        text(c, game.micMode ? "🎤 seu barulho" : "barulho (simulado)",
                w / 2f, meterY - dp(8), 12, Color.WHITE, Paint.Align.CENTER, false);
        RectF track = new RectF(meterX, meterY, meterX + meterW, meterY + dp(10));
        paint.setColor(Color.argb(90, 255, 255, 255));
        c.drawRoundRect(track, dp(5), dp(5), paint);
        double frac = Logic.clamp(game.relDbNow / 34.0, 0, 1);
        int meterColor = game.noiseNow == Logic.Noise.LOUD ? Color.rgb(240, 60, 50)
                : game.noiseNow == Logic.Noise.WHISPER ? Color.rgb(245, 200, 80)
                : Color.rgb(110, 220, 140);
        paint.setColor(meterColor);
        c.drawRoundRect(new RectF(track.left, track.top,
                track.left + track.width() * (float) frac, track.bottom),
                dp(5), dp(5), paint);
        paint.setColor(Color.WHITE);
        float whisperX = meterX + meterW * (float) (Logic.WHISPER_DB / 34.0);
        float loudX = meterX + meterW * (float) (Logic.LOUD_DB / 34.0);
        c.drawRect(whisperX, meterY - dp(2), whisperX + dp(2), meterY + dp(12), paint);
        c.drawRect(loudX, meterY - dp(2), loudX + dp(2), meterY + dp(12), paint);
        String noiseLabel = game.noiseNow == Logic.Noise.LOUD ? "ALTO DEMAIS!"
                : game.noiseNow == Logic.Noise.WHISPER ? "ele pode ouvir..."
                : "silêncio";
        text(c, noiseLabel, w / 2f, meterY + dp(28), 12, meterColor,
                Paint.Align.CENTER, true);

        // Mensagem do celular / bilhete (cartão no topo).
        if (System.currentTimeMillis() < game.messageUntilMs
                && !game.messageTitle.isEmpty()) {
            float pw = Math.min(dp(460), w * 0.62f);
            float px0 = w / 2f - pw / 2f;
            long msgAge = System.currentTimeMillis() - game.messageAtMs;
            float slide = Math.min(1f, msgAge / 260f);
            float py0 = dp(52) - dp(46) * (1f - slide) * (1f - slide);
            paint.setColor(Color.argb(228, 16, 18, 24));
            c.drawRoundRect(new RectF(px0, py0, px0 + pw, py0 + dp(122)),
                    dp(16), dp(16), paint);
            paint.setColor(Color.argb(255, 70, 160, 90));
            c.drawRoundRect(new RectF(px0, py0, px0 + pw, py0 + dp(6)),
                    dp(3), dp(3), paint);
            text(c, game.messageTitle, px0 + dp(16), py0 + dp(32), 15,
                    Color.rgb(160, 235, 180), Paint.Align.LEFT, true);
            wrapText(c, game.messageBody, px0 + dp(16), py0 + dp(58),
                    pw - dp(32), 14, Color.WHITE);
        }

        // Calibração do microfone.
        if (game.state == GameView.State.CALIBRATING) {
            paint.setColor(Color.argb(190, 0, 0, 0));
            c.drawRect(0, 0, w, h, paint);
            text(c, "🤫 Silêncio...", w / 2f, h / 2f - dp(16), 26, Color.WHITE,
                    Paint.Align.CENTER, true);
            text(c, "calibrando o microfone no seu quarto",
                    w / 2f, h / 2f + dp(12), 14, Color.rgb(200, 200, 200),
                    Paint.Align.CENTER, false);
            text(c, String.valueOf(Math.max(1, (int) Math.ceil(game.calibrationLeft))),
                    w / 2f, h / 2f + dp(58), 40, Color.rgb(150, 235, 170),
                    Paint.Align.CENTER, true);
            return;
        }

        // Mira LIMPA (0.5.0): só a cruz, sem círculo e sem bolinhas.
        if (!game.hidden && !game.paused && !game.localMonster) {
            float cx = w / 2f, cy = h / 2f;
            boolean hot = game.crosshairHot;
            float gap = dp(hot ? 5 : 4), len = dp(hot ? 13 : 9);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(4.5f));
            paint.setColor(Color.argb(140, 0, 0, 0));
            for (int i = 0; i < 4; i++) {
                float dx = i == 0 ? 1 : i == 1 ? -1 : 0;
                float dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                c.drawLine(cx + dx * gap, cy + dy * gap,
                        cx + dx * (gap + len), cy + dy * (gap + len), paint);
            }
            paint.setStrokeWidth(dp(2.2f));
            paint.setColor(hot ? Color.rgb(255, 210, 90)
                    : Color.argb(215, 255, 255, 255));
            for (int i = 0; i < 4; i++) {
                float dx = i == 0 ? 1 : i == 1 ? -1 : 0;
                float dy = i == 2 ? 1 : i == 3 ? -1 : 0;
                c.drawLine(cx + dx * gap, cy + dy * gap,
                        cx + dx * (gap + len), cy + dy * (gap + len), paint);
            }
            paint.setStrokeCap(Paint.Cap.BUTT);
            if (hot && !game.interactLabel.isEmpty()) {
                text(c, game.interactLabel, cx, cy + dp(42), 14,
                        Color.rgb(255, 230, 170), Paint.Align.CENTER, true);
            }
        }
        // Setinha do objetivo por dificuldade (0.6.0): Fácil sempre
        // (com distância), Médio só de vez em quando (sem distância),
        // Difícil/Pesadelo nunca — quem decide é o GameView/Logic.
        if (!game.localMonster && game.objectiveArrowVisible
                && !Float.isNaN(game.objectiveBearingDeg)
                && game.objectiveDist > 1.2f) {
            double brg = Math.toRadians(game.objectiveBearingDeg);
            float ax = w / 2f + (float) Math.sin(brg) * dp(64);
            float ay = h / 2f - (float) Math.cos(brg) * dp(64);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(210, 255, 205, 90));
            android.graphics.Path tri = new android.graphics.Path();
            float s1 = dp(9);
            tri.moveTo(ax + (float) Math.sin(brg) * s1,
                    ay - (float) Math.cos(brg) * s1);
            tri.lineTo(ax + (float) Math.cos(brg) * s1 * 0.7f,
                    ay + (float) Math.sin(brg) * s1 * 0.7f);
            tri.lineTo(ax - (float) Math.cos(brg) * s1 * 0.7f,
                    ay - (float) Math.sin(brg) * s1 * 0.7f);
            tri.close();
            c.drawPath(tri, paint);
            if (game.objectiveArrowDistance) {
                text(c, Math.round(game.objectiveDist) + "m", ax, ay + dp(24), 11,
                        Color.rgb(255, 220, 150), Paint.Align.CENTER, true);
            }
        }
        // Ondas de barulho do monstro cego (direção + intensidade).
        if (game.localMonster) {
            float[] waves = game.noiseWaves;
            for (int i = 0; i + 2 < waves.length; i += 3) {
                double brg = Math.toRadians(waves[i]);
                float inten = waves[i + 1], age = waves[i + 2];
                float rad = dp(70) + age * dp(150);
                float ax = w / 2f + (float) Math.sin(brg) * rad;
                float ay = h / 2f - (float) Math.cos(brg) * rad;
                int alpha = (int) (230 * inten * (1f - age));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2 + inten * 4));
                paint.setColor(Color.argb(Math.max(0, alpha), 255, 55, 45));
                float arcR = dp(16 + inten * 30);
                float startAng = (float) Math.toDegrees(brg) - 90f - 32f;
                c.drawArc(new RectF(ax - arcR, ay - arcR, ax + arcR, ay + arcR),
                        startAng, 64f, false, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(Math.max(0, alpha), 255, 90, 70));
                c.drawCircle(ax, ay, dp(3 + inten * 4), paint);
            }
            text(c, "👂 você é o monstro cego — siga os barulhos",
                    w / 2f, dp(34), 15, Color.rgb(255, 120, 105),
                    Paint.Align.CENTER, true);
            if (game.sonarCooldownLeft > 0.05) {
                text(c, "grito/sonar em " + (int) Math.ceil(game.sonarCooldownLeft) + "s",
                        w / 2f, h - dp(112), 13, Color.rgb(170, 200, 255),
                        Paint.Align.CENTER, true);
            } else {
                text(c, "GRITAR revela a casa por 1s (botão SONAR)",
                        w / 2f, h - dp(112), 13, Color.rgb(170, 200, 255),
                        Paint.Align.CENTER, true);
            }
        }
        // Nomes dos outros jogadores projetados na tela.
        if (!game.remoteLabels.isEmpty()) {
            for (String part : game.remoteLabels.split(";")) {
                String[] f = part.split(",", 3);
                if (f.length < 3) continue;
                try {
                    float lx = Float.parseFloat(f[0]) * w;
                    float ly = Float.parseFloat(f[1]) * h;
                    text(c, f[2], lx, ly, 12, Color.rgb(255, 235, 200),
                            Paint.Align.CENTER, true);
                } catch (NumberFormatException ignored) {}
            }
        }
        if (game.spectator) {
            text(c, game.escapedLocal ? "Você escapou! Assistindo..."
                            : "Capturado! Assistindo como fantasma...",
                    w / 2f, dp(58), 15, Color.rgb(190, 220, 255),
                    Paint.Align.CENTER, true);
        }
        if (game.carryingToy) {
            text(c, "🧸 carregando o ursinho: leve ao tapete do quarto da criança",
                    w / 2f, h - dp(112), 13, Color.rgb(255, 220, 170),
                    Paint.Align.CENTER, true);
        }

        // Joystick padrão mobile: círculo branco gigante + bolinha branca.
        float jcx = joyCenterX(), jcy = joyCenterY(), jr = joyRadius();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(joyPointer != -1 ? 52 : 34, 255, 255, 255));
        c.drawCircle(jcx, jcy, jr, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(Color.argb(175, 255, 255, 255));
        c.drawCircle(jcx, jcy, jr, paint);
        paint.setColor(Color.argb(70, 255, 255, 255));
        c.drawCircle(jcx, jcy, jr * 0.62f, paint);
        paint.setStyle(Paint.Style.FILL);
        float kx = joyKnobX >= 0 ? joyKnobX : jcx;
        float ky = joyKnobY >= 0 ? joyKnobY : jcy;
        paint.setColor(Color.argb(joyPointer != -1 ? 215 : 165, 255, 255, 255));
        c.drawCircle(kx, ky, dp(31), paint);
        paint.setColor(Color.argb(90, 0, 0, 0));
        c.drawCircle(kx, ky, dp(7), paint);

        // Botões no mesmo padrão: círculos brancos translúcidos.
        boolean canUse = !game.interactLabel.isEmpty();
        // Rótulo da ação aparece UMA vez só, embaixo da mira (0.5.0).
        drawCircleButton(c, interactCx(), interactCy(), interactR(),
                game.localMonster ? "GRITAR" : "USAR",
                game.localMonster ? game.sonarCooldownLeft <= 0.05 : canUse);
        drawCircleButton(c, runCx(), runCy(), runR(), "CORRER", game.runHeld);
        drawCircleButton(c, crouchCx(), crouchCy(), crouchR(),
                game.localMonster ? "DEVAGAR" : "AGACHAR", game.crouched);
        drawCircleButton(c, flashCx(), flashCy(), flashR(),
                game.localMonster ? "SONAR" : "LANTERNA",
                game.localMonster ? game.sonarCooldownLeft <= 0.05
                        : game.flashlightOn);
        // Pilha da lanterna sob o botao (só sobrevivente).
        if (!game.localMonster) {
        RectF batBar = new RectF(flashCx() - dp(30), flashCy() + flashR() + dp(6),
                flashCx() + dp(30), flashCy() + flashR() + dp(12));
        paint.setColor(Color.argb(150, 0, 0, 0));
        c.drawRoundRect(batBar, dp(3), dp(3), paint);
        paint.setColor(game.battery < 22 ? Color.rgb(240, 80, 60)
                : Color.rgb(250, 220, 130));
        c.drawRoundRect(new RectF(batBar.left, batBar.top,
                batBar.left + batBar.width() * Math.max(0f, Math.min(1f, game.battery / 100f)),
                batBar.bottom), dp(3), dp(3), paint);
        text(c, "🔋 x" + game.batteriesGot, flashCx(),
                flashCy() + flashR() + dp(30), 12,
                Color.rgb(190, 240, 190), Paint.Align.CENTER, true);
        }
        if (game.crouched) {
            text(c, "agachado: lento e quieto", crouchCx(),
                    crouchCy() - crouchR() - dp(8), 11,
                    Color.rgb(190, 235, 200), Paint.Align.CENTER, false);
        }
        drawCircleButton(c, pauseCx(), pauseCy(), pauseR(), "❚❚", false);

        // Escondido: visao por fresta, tela escurecida.
        if (game.hidden) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(232, 0, 0, 0));
            c.drawRect(0, 0, w, h * 0.34f, paint);
            c.drawRect(0, h * 0.66f, w, h, paint);
            paint.setColor(Color.argb(120, 0, 0, 0));
            c.drawRect(0, h * 0.34f, w * 0.16f, h * 0.66f, paint);
            c.drawRect(w * 0.84f, h * 0.34f, w, h * 0.66f, paint);
            text(c, "ESCONDIDO - fique quieto", w / 2f, h * 0.30f, 15,
                    Color.rgb(200, 220, 205), Paint.Align.CENTER, true);
        }

        // Pausa.
        if (game.paused) {
            paint.setColor(Color.argb(200, 0, 0, 0));
            c.drawRect(0, 0, w, h, paint);
            text(c, "Pausado", w / 2f, h / 2f - dp(86), 28, Color.WHITE,
                    Paint.Align.CENTER, true);
            drawButton(c, resumeBtn(), "Continuar", false);
            drawButton(c, menuBtn(), "Voltar ao menu", false);
        }
        postInvalidateDelayed(50);
    }
}
