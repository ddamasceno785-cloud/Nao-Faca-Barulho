package com.davi.naofacabarulho;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Lógica pura do jogo (sem Android), testável fora do aparelho. */
public final class Logic {
    private Logic() {}

    // ---------- Ruído ----------
    public enum Noise { QUIET, WHISPER, LOUD }

    /** Limiares em dB acima do silêncio ambiente calibrado. */
    public static final double WHISPER_DB = 10.0;
    public static final double LOUD_DB = 20.0;
    public static final double SILENCE_OK_DB = 8.0;

    /**
     * Classifica o barulho relativo ao ambiente.
     * sensibilidade maior = limiares menores (jogo mais cruel).
     */
    public static Noise classify(double relDb, double sensitivity) {
        double s = clamp(sensitivity, 0.4, 2.5);
        if (relDb >= LOUD_DB / s) return Noise.LOUD;
        if (relDb >= WHISPER_DB / s) return Noise.WHISPER;
        return Noise.QUIET;
    }

    public static boolean isSilenceOk(double relDb, double sensitivity) {
        double s = clamp(sensitivity, 0.4, 2.5);
        return relDb < SILENCE_OK_DB / s;
    }

    /** Faixa de sussurro: som presente, mas sem passar do limiar alto. */
    public static boolean isWhisperBand(double relDb, double sensitivity) {
        return classify(relDb, sensitivity) == Noise.WHISPER;
    }

    /** RMS (0..1) para dBFS. Silêncio digital vira -90. */
    public static double rmsToDb(double rms) {
        if (rms <= 1e-6) return -90.0;
        return 20.0 * Math.log10(rms);
    }

    /** Linha de base do ambiente a partir das amostras de calibração (mediana). */
    public static double baselineFromSamples(List<Double> dbSamples) {
        if (dbSamples == null || dbSamples.isEmpty()) return -55.0;
        List<Double> sorted = new ArrayList<>(dbSamples);
        Collections.sort(sorted);
        double median = sorted.get(sorted.size() / 2);
        // Não deixa a base absurda: quarto real fica entre -75 e -35 dBFS.
        return clamp(median, -75.0, -35.0);
    }

    // ---------- Tarefas dinâmicas ----------
    /** Tarefas que mudam no meio da partida (0.5.0: 21 tipos). */
    public enum TaskType {
        SILENCE, WHISPER, FUSE, CANDLES,
        PAGES, TV, WINDOWS, TOY, BREAKER, HIDE, BATTERY,
        PHOTOS, ALTAR, GATE, GENERATOR, CURTAINS, DOLL_ALTAR,
        SHED_KEY, MIRROR, YARD_PAGES, DISTRACT
    }

    /** Sorteia N tarefas distintas em ordem variável. */
    public static List<TaskType> drawTasks(Random rnd, int count, boolean micMode) {
        List<TaskType> all = new ArrayList<>();
        Collections.addAll(all, TaskType.values());
        if (!micMode) all.remove(TaskType.WHISPER); // sem mic, sussurro não existe
        Collections.shuffle(all, rnd);
        int n = Math.max(1, Math.min(count, all.size()));
        return new ArrayList<>(all.subList(0, n));
    }

    /** Compatibilidade: 3 tarefas com microfone. */
    public static List<TaskType> drawTasks(Random rnd) {
        return drawTasks(rnd, 3, true);
    }

    /** Sorteia um índice de ponto (chave/fusível) dentro do intervalo. */
    public static int drawSpot(Random rnd, int count) {
        if (count <= 1) return 0;
        return rnd.nextInt(count);
    }

    /**
     * Progressó de tarefa por tempo sustentado (silêncio/sussurro).
     * Avança quando a condição vale; recua devagar quando não vale.
     */
    public static final class SustainedTask {
        public final double neededSeconds;
        public double progress;
        public SustainedTask(double neededSeconds) { this.neededSeconds = neededSeconds; }
        public boolean update(boolean conditionOk, double dt) {
            if (conditionOk) progress += dt;
            else progress = Math.max(0.0, progress - dt * 0.7);
            return done();
        }
        public boolean done() { return progress >= neededSeconds; }
        public double fraction() { return clamp(progress / neededSeconds, 0, 1); }
    }

    // ---------- Colisão ----------
    /** Caixa alinhada aos eixos no plano XZ. */
    public static final class Box {
        public final float minX, maxX, minZ, maxZ;
        public Box(float minX, float maxX, float minZ, float maxZ) {
            this.minX = Math.min(minX, maxX); this.maxX = Math.max(minX, maxX);
            this.minZ = Math.min(minZ, maxZ); this.maxZ = Math.max(minZ, maxZ);
        }
        public boolean contains(float x, float z, float r) {
            return x > minX - r && x < maxX + r && z > minZ - r && z < maxZ + r;
        }
    }

    /**
     * Move um círculo (x,z,raio) por (dx,dz) resolvendo eixo a eixo,
     * o que permite deslizar ao longo das paredes. Retorna {novoX, novoZ}.
     */
    public static float[] moveCircle(float x, float z, float dx, float dz, float r, List<Box> walls) {
        // Subpassos pequenos: movimento rápido nunca atravessa parede fina.
        float dist = (float) Math.sqrt(dx * dx + dz * dz);
        int steps = Math.max(1, (int) Math.ceil(dist / 0.08f));
        float sx = dx / steps, sz = dz / steps;
        float cx = x, cz = z;
        for (int i = 0; i < steps; i++) {
            float nx = cx + sx;
            for (Box b : walls) {
                // Quem já está dentro da área expandida pode sair dela.
                if (b.contains(nx, cz, r) && !b.contains(cx, cz, r)) { nx = cx; break; }
            }
            float nz = cz + sz;
            for (Box b : walls) {
                if (b.contains(nx, nz, r) && !b.contains(nx, cz, r)) { nz = cz; break; }
            }
            cx = nx; cz = nz;
        }
        return new float[]{cx, cz};
    }

    /** Segmento (x1,z1)-(x2,z2) cruza alguma parede? (linha de visão) */
    public static boolean segmentBlocked(float x1, float z1, float x2, float z2, List<Box> walls) {
        for (Box b : walls) {
            if (segmentIntersectsBox(x1, z1, x2, z2, b)) return true;
        }
        return false;
    }

    static boolean segmentIntersectsBox(float x1, float z1, float x2, float z2, Box b) {
        // Slab test.
        float dx = x2 - x1, dz = z2 - z1;
        float tmin = 0f, tmax = 1f;
        if (Math.abs(dx) < 1e-6f) {
            if (x1 < b.minX || x1 > b.maxX) return false;
        } else {
            float t1 = (b.minX - x1) / dx, t2 = (b.maxX - x1) / dx;
            tmin = Math.max(tmin, Math.min(t1, t2));
            tmax = Math.min(tmax, Math.max(t1, t2));
            if (tmin > tmax) return false;
        }
        if (Math.abs(dz) < 1e-6f) {
            if (z1 < b.minZ || z1 > b.maxZ) return false;
        } else {
            float t1 = (b.minZ - z1) / dz, t2 = (b.maxZ - z1) / dz;
            tmin = Math.max(tmin, Math.min(t1, t2));
            tmax = Math.min(tmax, Math.max(t1, t2));
            if (tmin > tmax) return false;
        }
        // Ignora contato só nas pontas (quem olha encostado na parede).
        return tmax > 0.02f && tmin < 0.98f;
    }

    // ---------- Controles ----------
    /**
     * Arrastar na tela -> rotação da câmera (padrão FPS mobile, SEM inverter).
     * Frente do jogador é (-sin(yaw), -cos(yaw)): para olhar para a DIREITA
     * ao arrastar para a direita (dx>0), o yaw precisa DIMINUIR.
     * Arrastar para cima (dy<0) olha para cima (pitch aumenta).
     * Retorna {deltaYaw, deltaPitch} em radianos.
     */
    public static float[] lookDelta(float dxPx, float dyPx) {
        return new float[]{-dxPx * 0.0042f, -dyPx * 0.0035f};
    }

    /**
     * Vetor do joystick limitado ao círculo: entrada é o deslocamento do
     * polegar em px a partir do centro; saída {x, y} em -1..1, com y>0
     * empurrando para cima (frente). Fora do círculo, satura na borda.
     */
    public static float[] joystickVector(float dxPx, float dyPx, float radiusPx) {
        if (radiusPx <= 0) return new float[]{0, 0};
        float len = (float) Math.sqrt(dxPx * dxPx + dyPx * dyPx);
        float scale = len > radiusPx ? radiusPx / len : 1f;
        return new float[]{dxPx * scale / radiusPx, -dyPx * scale / radiusPx};
    }

    /** Posição da bolinha do joystick (px a partir do centro), presa ao círculo. */
    public static float[] joystickKnob(float dxPx, float dyPx, float radiusPx) {
        float[] v = joystickVector(dxPx, dyPx, radiusPx);
        return new float[]{v[0] * radiusPx, -v[1] * radiusPx};
    }

    /** O som do próprio jogo deve ser ignorado pelo microfone neste instante? */
    public static boolean micShouldIgnore(long nowMs, long ignoreUntilMs) {
        return nowMs < ignoreUntilMs;
    }


    // ---------- Dificuldade / opções ----------
    public enum Difficulty { FACIL, NORMAL, PESADELO }

    /** Quantas tarefas mudando no meio cada dificuldade pede. */
    public static int tasksForDifficulty(Difficulty d) {
        switch (d) {
            case FACIL: return 3;
            case PESADELO: return 5;
            default: return 4;
        }
    }

    /** Multiplicador de velocidade da entidade. */
    public static double monsterSpeedFactor(Difficulty d) {
        switch (d) {
            case FACIL: return 0.82;
            case PESADELO: return 1.18;
            default: return 1.0;
        }
    }

    /** Multiplicador do ouvido da entidade (sussurro/loud mais faceis). */
    public static double monsterHearingFactor(Difficulty d) {
        switch (d) {
            case FACIL: return 0.8;
            case PESADELO: return 1.25;
            default: return 1.0;
        }
    }

    /** Escuridao ambiente (0 = breu, 1 = claro). Pesadelo e mais escuro. */
    public static double darknessFactor(Difficulty d) {
        switch (d) {
            case FACIL: return 1.35;
            case PESADELO: return 0.55;
            default: return 0.85;
        }
    }

    // ---------- Agachar / lanterna / esconderijo ----------
    /** Velocidade do jogador conforme postura (m/s). */
    public static float playerSpeed(boolean running, boolean crouched) {
        if (crouched) return 1.12f;      // lento, mas quase sem barulho
        return running ? 3.9f : 2.35f;
    }

    /** Barulho simulado (modo sem microfone) conforme postura. */
    public static double simNoiseFor(boolean running, boolean crouched, boolean moving) {
        if (!moving) return 0;
        if (crouched) return 2.5;
        return running ? 17.0 : 7.0;
    }

    /**
     * Distancia em que a entidade enxerga o jogador (linha de visao livre).
     * Correr e lanterna acesa entregam; agachar protege.
     */
    public static double detectionRange(boolean running, boolean crouched,
                                        boolean flashlightOn) {
        double r = 3.2;
        if (running) r += 2.6;
        if (flashlightOn) r += 1.6;
        if (crouched) r -= 1.3;
        return Math.max(1.1, r);
    }

    /**
     * Escondido de verdade? Se ela NAO viu entrar, não acha.
     * Se viu entrar de perto, arranca do esconderijo.
     */
    public static boolean hiddenIsSafe(boolean monsterSawEnter) {
        return !monsterSawEnter;
    }

    /** Alcance de interação generosó e justo (metros). */
    public static final float INTERACT_RANGE = 2.65f;

    /**
     * Pode interagir? Perto o bastante e olhando mais ou menos para o alvo
     * (dot do olhar com a direcao do alvo). Encostado, vale qualquer olhar:
     * era assim que a vela do quarto ficava impossivel na 0.2.0.
     */
    public static boolean canInteract(float dist, float facingDot) {
        if (dist > INTERACT_RANGE) return false;
        return dist < 1.25f || facingDot > -0.15f;
    }

    // ---------- Mira central (0.4.0) ----------
    /**
     * A mira (centro da câmera) está sobre o alvo? Cone generoso de ~32°
     * (dot > 0.85) para item pequeno; alvo grande (porta/esconderijo)
     * aceita cone mais aberto de perto; encostado sempre vale, para
     * nunca repetir o bug da vela/urso de prompt que não aparece.
     */
    public static boolean aimEligible(float dist, float aimDot, boolean bigTarget) {
        if (dist > INTERACT_RANGE) return false;
        if (dist < 1.05f) return true;
        if (aimDot > 0.85f) return true;
        return bigTarget && dist < 1.9f && aimDot > 0.55f;
    }

    /**
     * Pontuação da mira: quem está mais no centro ganha; distância e
     * prioridade da tarefa desempatam. É isto que impede um bilhete ou
     * esconderijo perto de roubar o USAR do ursinho mirado.
     */
    public static float aimScore(float dist, float aimDot, float priority) {
        return aimDot * 2.6f - dist * 0.28f + priority * 0.16f;
    }

    /** Distância até a primeira parede na direção do olhar (oclusão barata
     *  do círculo da lanterna: além da parede, a luz morre). */
    public static float rayHitDistance(float x, float z, float dx, float dz,
                                       float maxDist, List<Box> walls) {
        float len = (float) Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-5f) return maxDist;
        dx /= len; dz /= len;
        for (float d = 0.25f; d <= maxDist; d += 0.12f) {
            float px = x + dx * d, pz = z + dz * d;
            for (Box b : walls) {
                if (px > b.minX && px < b.maxX && pz > b.minZ && pz < b.maxZ) {
                    return d;
                }
            }
        }
        return maxDist;
    }

    /** Intensidade do círculo da lanterna conforme o ângulo (espelha o
     *  shader): centro forte, borda definida, fora do círculo ~0. */
    public static double flashlightCone(double dot) {
        double outer = smoothstep(0.845, 0.965, dot);
        double hotspot = smoothstep(0.968, 0.998, dot);
        return outer * 0.75 + hotspot * 0.65;
    }

    public static double smoothstep(double edge0, double edge1, double x) {
        double t = clamp((x - edge0) / (edge1 - edge0), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /** Carga da lanterna depois de pegar uma bateria espalhada. */
    public static float batteryAfterPickup(float current) {
        return Math.min(100f, Math.max(0f, current) + 65f);
    }

    // ---------- Completude das tarefas ----------
    public static final int CANDLES_NEEDED = 4;
    public static final int PAGES_NEEDED = 3;
    public static final int WINDOWS_NEEDED = 3;
    public static final int PHOTOS_NEEDED = 3;
    public static final int ALTAR_NEEDED = 3;
    public static final int CURTAINS_NEEDED = 3;
    public static final int YARD_PAGES_NEEDED = 3;

    /** Quantas ações de interação cada tarefa pede (sustentadas = 1 ciclo). */
    public static int taskActionsNeeded(TaskType t) {
        switch (t) {
            case CANDLES: return CANDLES_NEEDED;
            case PAGES: return PAGES_NEEDED;
            case WINDOWS: return WINDOWS_NEEDED;
            case TOY: return 2; // pegar + deixar no tapete
            case PHOTOS: return PHOTOS_NEEDED;
            case ALTAR: return ALTAR_NEEDED;
            case CURTAINS: return CURTAINS_NEEDED;
            case YARD_PAGES: return YARD_PAGES_NEEDED;
            case DOLL_ALTAR: return 2; // pegar a boneca + deixar no altar
            case SHED_KEY: return 2; // achar a chave + destrancar o galpão
            case DISTRACT: return 2; // pegar a lata + jogar (barulho longe)
            default: return 1;
        }
    }

    /** Contador de ações de uma tarefa: completa ao atingir o necessário. */
    public static final class TaskCounter {
        public final int needed;
        public int done;
        public TaskCounter(TaskType t) { needed = taskActionsNeeded(t); }
        public boolean act() { done++; return complete(); }
        public boolean complete() { return done >= needed; }
    }

    // ---------- Animação procedural ----------
    /** Balanço dos braços do monstro andando (radianos, alternado). */
    public static double monsterArmSwing(double phase, boolean chase) {
        return Math.sin(phase) * (chase ? 0.55 : 0.38);
    }

    /** Sobe-e-desce do corpo do monstro ao andar (metros). */
    public static double monsterBob(double phase, boolean moving) {
        return moving ? Math.abs(Math.sin(phase)) * 0.07 : Math.sin(phase * 0.35) * 0.02;
    }

    /** Inclinação de cabeça investigando (farejando o ar). */
    public static double monsterHeadTilt(double t, boolean investigate) {
        return investigate ? Math.sin(t * 1.9) * 0.34 : Math.sin(t * 0.8) * 0.08;
    }

    // ---------- Objetivo / otimização (0.5.0) ----------
    /** Brilho pulsante NO objeto procurado (sem coluna de luz): 0..1. */
    public static double objectiveGlow(double tSec, double dist) {
        double pulse = 0.55 + 0.45 * Math.sin(tSec * 3.4);
        double near = clamp(1.15 - dist / 14.0, 0.18, 1.0);
        return pulse * near;
    }

    /** Ângulo do objetivo relativo à câmera, graus -180..180 (0=frente).
     *  Positivo = objetivo à direita da mira. */
    public static double objectiveBearingDeg(double px, double pz, double yaw,
                                             double tx, double tz) {
        double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
        double dx = tx - px, dz = tz - pz;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return 0;
        dx /= len; dz /= len;
        double dot = fx * dx + fz * dz;
        double cross = fx * dz - fz * dx; // >0: alvo à direita da mira
        return Math.toDegrees(Math.atan2(cross, dot));
    }

    /** Governador de qualidade: 0=Leve, 1=Média, 2=Normal.
     *  Cai rápido se o FPS estiver baixo; sobe devagar só com folga. */
    public static int governedQuality(int current, double fps, boolean auto) {
        if (!auto) return current;
        int q = (int) clamp(current, 0, 2);
        if (fps < 22 && q > 0) return q - 1;
        if (fps < 27 && q > 1) return 1;
        if (fps > 34 && q < 2) return q + 1;
        return q;
    }

    /** Raio de culling de móveis por nível de qualidade (metros). */
    public static float modelCullDistance(int quality) {
        return quality <= 0 ? 9.5f : quality == 1 ? 11.5f : 13f;
    }

    // ---------- Nota final ----------
    public static String grade(double seconds, int heardCount, double maxRelDb) {
        double score = seconds + heardCount * 18.0 + Math.max(0, maxRelDb - 20) * 1.5;
        if (score < 150) return "S — fantasma";
        if (score < 220) return "A — quase invisível";
        if (score < 320) return "B — ele ouviu, mas você escapou";
        if (score < 460) return "C — barulhento";
        return "D — ele sabe seu nome agora";
    }

    public static String formatTime(double seconds) {
        int s = (int) Math.max(0, seconds);
        return String.format("%d:%02d", s / 60, s % 60);
    }

    public static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}

