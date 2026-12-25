package com.davi.naofacabarulho;

import java.util.ArrayDeque;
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


    // ---------- Navegação do monstro (0.6.2) ----------
    /**
     * Correção do bug relatado pelo Davi: jogador parado encostado na
     * parede (em pé ou agachado) deixava o monstro "bugado" na frente
     * dele, de braços abertos, sem capturar nem ir embora. Causas:
     * o alvo era a posição exata do jogador atrás de móvel/parede, onde
     * a colisão mantém o centro do monstro a ~0,95-1,1 m (captura era
     * 0,85 m); a rota era recalculada todo frame e alternava entre o
     * centro do cômodo e o jogador, fazendo ele deslizar em volta do
     * móvel sem progresso; o detector de "preso" nunca disparava porque
     * ele se mexia; e a linha de visão zerava o timer de desistir.
     *
     * MonsterNav resolve com: rota estável (sem rebuild por frame),
     * perseguição direta quando o caminho está livre, detecção de
     * falta de progresso (não só de imobilidade), rota em grade (BFS)
     * contornando móveis até o ponto alcançável mais perto do alvo,
     * desvio lateral, e por fim agarrar no canto (jogador parado, ele
     * vendo/ouvindo, bem perto) ou desistir e voltar a patrulhar.
     */
    public static final float MONSTER_RADIUS = 0.34f;
    /**
     * Contato físico (0.6.3): centros a até 1,18 m capturam. O corpo
     * visual dele tem ~0,92 m de manto e braços longos; com 0,95 m ele
     * enchia a tela do Davi sem capturar quando móvel/parede mantinha
     * o centro a 1,0-1,3 m. Parede entre os dois continua protegendo.
     */
    public static final float MONSTER_CAPTURE_RADIUS = 1.18f;
    /** Alcance do braço em perseguição consciente, olhando pro jogador. */
    public static final float MONSTER_ARM_REACH = 1.42f;
    /** Agarrar no canto: só parado, perto e depois de tentar contornar. */
    public static final float MONSTER_GRAB_RADIUS = 1.55f;

    /** Dot da direção que o monstro encara com a direção do jogador. */
    public static double monsterFacingDot(double mx, double mz, double mYaw,
                                          double px, double pz) {
        double dx = px - mx, dz = pz - mz;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return 1.0;
        double fx = -Math.sin(mYaw), fz = -Math.cos(mYaw);
        return (fx * dx + fz * dz) / len;
    }

    /**
     * Captura justa e confiável (0.6.3): contato captura em qualquer
     * estado; em perseguição consciente, o braço alcança um pouco mais
     * se ele estiver voltado pro jogador. Nunca através de parede e
     * nunca em esconderijo seguro (sem ser visto entrar).
     */
    public static boolean monsterCaptureCheck(double dist, boolean safeHidden,
                                              boolean wallClear,
                                              boolean awareChase,
                                              double facingDot) {
        if (safeHidden || !wallClear || Double.isNaN(dist) || dist < 0) return false;
        if (dist <= MONSTER_CAPTURE_RADIUS) return true;
        return awareChase && dist <= MONSTER_ARM_REACH && facingDot > 0.10;
    }

    /**
     * Visão real (0.6.3): cone de ~130 graus, alcance por postura/
     * lanterna/dificuldade e parede bloqueando. Antes não havia cone:
     * ele "via" pelas costas e em silêncio, com cara de telepatia.
     * Lanterna acesa vaza luz pros lados (cone abre), mas só com linha
     * de visão livre. Encostado, ele percebe pelo contato.
     */
    public static boolean monsterCanSee(double dist, double facingDot,
                                        double detectRange, boolean wallClear,
                                        boolean safeHidden,
                                        boolean flashlightOn) {
        if (safeHidden || !wallClear || Double.isNaN(dist)) return false;
        if (dist <= MONSTER_CAPTURE_RADIUS) return true;
        if (dist > detectRange) return false;
        double cone = flashlightOn ? 0.02 : 0.42;
        return facingDot > cone;
    }

    /**
     * Velocidade com que a desconfiança visual vira perseguição:
     * de perto/lanterna/correndo é quase imediato; na borda do alcance,
     * agachado e quieto, leva um instante — dá tempo de congelar.
     */
    public static double sightSuspicionRate(double dist, double detectRange,
                                            boolean flashlightOn,
                                            boolean running,
                                            boolean crouched) {
        double closeness = clamp(1.25 - dist / Math.max(1.0, detectRange), 0.25, 1.25);
        double rate = 1.5 * closeness;
        if (flashlightOn) rate += 0.8;
        if (running) rate += 0.9;
        if (crouched) rate *= 0.65;
        return rate;
    }

    /**
     * Ponto que ele ouviu (0.6.3): barulho longe dá direção e área,
     * não GPS exato. De perto, ele localiza bem; de longe, vai até um
     * ponto aproximado na direção do som, com erro lateral. angleJitter
     * vem do sorteio do jogo (-1..1); nos testes é fixo.
     */
    public static float[] heardPoint(float mx, float mz, float px, float pz,
                                     boolean loud, double angleJitter) {
        double dx = px - mx, dz = pz - mz;
        double dist = Math.hypot(dx, dz);
        if (dist < 3.5) return new float[]{px, pz};
        double reach = loud ? Math.min(dist, 9.0) : Math.min(dist, 6.0);
        double ux = dx / dist, uz = dz / dist;
        double side = clamp(angleJitter, -1, 1)
                * Math.min(2.4, dist * (loud ? 0.16 : 0.24));
        return new float[]{(float) (mx + ux * reach - uz * side),
                (float) (mz + uz * reach + ux * side)};
    }

    /**
     * Chunk de estrutura visível? (0.6.3) Conservador de propósito:
     * só corta se o bloco INTEIRO estiver atrás do plano da câmera ou
     * longe demais pelo ponto mais perto. Antes cortava pelo centro do
     * bloco de 6,5 m e parede visível sumia, deixando bilhete/disjuntor
     * flutuando no vão (prints do Davi no gráfico baixo).
     */
    public static boolean staticChunkVisible(float camX, float camZ,
                                             float dirX, float dirZ,
                                             float minX, float maxX,
                                             float minZ, float maxZ,
                                             int quality) {
        float nearX = clampF(camX, minX, maxX);
        float nearZ = clampF(camZ, minZ, maxZ);
        double nearDist = Math.hypot(nearX - camX, nearZ - camZ);
        double maxDist = quality <= 0 ? 19.0 : quality == 1 ? 22.0 : 26.0;
        if (nearDist > maxDist) return false;
        // Atrás só se TODOS os cantos estiverem atrás, com margem.
        float[][] corners = {{minX, minZ}, {minX, maxZ}, {maxX, minZ}, {maxX, maxZ}};
        double bestDot = -1e9;
        for (float[] c : corners) {
            double dot = (c[0] - camX) * dirX + (c[1] - camZ) * dirZ;
            if (dot > bestDot) bestDot = dot;
        }
        return bestDot > -2.5;
    }

    private static float clampF(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public enum NavEvent { NONE, ARRIVED, ABANDONED, GRAB }

    public static final class NavResult {
        public float x, z, dirX, dirZ, actualSpeed;
        public boolean moving;
        public NavEvent event = NavEvent.NONE;
    }

    /** Ponto livre para um círculo de raio r (fora de toda colisão)? */
    public static boolean pointFree(float x, float z, float r, List<Box> walls) {
        for (Box b : walls) if (b.contains(x, z, r)) return false;
        return true;
    }

    /**
     * Segmento livre para um círculo de raio r (caixas expandidas).
     * Caixas que já contêm uma das pontas são ignoradas: quem está
     * encostado pode sair, igual ao moveCircle.
     */
    public static boolean segmentClearRadius(float x1, float z1,
                                             float x2, float z2,
                                             float r, List<Box> walls) {
        for (Box b : walls) {
            if (b.contains(x1, z1, r) || b.contains(x2, z2, r)) continue;
            Box e = new Box(b.minX - r, b.maxX + r, b.minZ - r, b.maxZ + r);
            if (segmentIntersectsBox(x1, z1, x2, z2, e)) return false;
        }
        return true;
    }

    /**
     * Rota em grade (BFS, célula de 0,35 m) contornando móveis/paredes
     * até o alvo ou, se o alvo está num bolso inalcançável (jogador
     * encostado atrás do sofá), até a célula livre mais perto dele.
     * Retorna waypoints simplificados (só mudanças de direção).
     */
    public static List<float[]> gridPath(float sx, float sz, float tx, float tz,
                                         float radius, List<Box> walls,
                                         float minX, float maxX,
                                         float minZ, float maxZ) {
        final float cell = 0.35f;
        int w = Math.max(1, (int) Math.ceil((maxX - minX) / cell));
        int h = Math.max(1, (int) Math.ceil((maxZ - minZ) / cell));
        boolean[] free = new boolean[w * h];
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                float cx = minX + (i + 0.5f) * cell;
                float cz = minZ + (j + 0.5f) * cell;
                free[j * w + i] = pointFree(cx, cz, radius, walls);
            }
        }
        int start = nearestFreeCell(sx, sz, free, w, h, minX, minZ, cell);
        int goal = nearestFreeCell(tx, tz, free, w, h, minX, minZ, cell);
        List<float[]> out = new ArrayList<>();
        if (start < 0 || goal < 0) return out;
        int[] parent = new int[w * h];
        java.util.Arrays.fill(parent, -2);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        parent[start] = -1;
        queue.add(start);
        final int[][] dirs = {{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
        while (!queue.isEmpty()) {
            int cur = queue.poll();
            if (cur == goal) break;
            int ci = cur % w, cj = cur / w;
            for (int[] d : dirs) {
                int ni = ci + d[0], nj = cj + d[1];
                if (ni < 0 || nj < 0 || ni >= w || nj >= h) continue;
                int n = nj * w + ni;
                if (!free[n] || parent[n] != -2) continue;
                // Diagonal não corta quina de móvel/parede.
                if (d[0] != 0 && d[1] != 0
                        && (!free[cj * w + ni] || !free[nj * w + ci])) continue;
                parent[n] = cur;
                queue.add(n);
            }
        }
        if (parent[goal] == -2) return out;
        List<Integer> cells = new ArrayList<>();
        for (int c = goal; c != -1; c = parent[c]) cells.add(c);
        Collections.reverse(cells);
        int prevDi = 99, prevDj = 99;
        for (int k = 1; k < cells.size(); k++) {
            int a = cells.get(k - 1), b = cells.get(k);
            int di = (b % w) - (a % w), dj = (b / w) - (a / w);
            boolean last = k == cells.size() - 1;
            if (last || di != prevDi || dj != prevDj) {
                float cx = minX + ((b % w) + 0.5f) * cell;
                float cz = minZ + ((b / w) + 0.5f) * cell;
                if (out.isEmpty()
                        || Math.hypot(cx - out.get(out.size() - 1)[0],
                                      cz - out.get(out.size() - 1)[1]) > 0.1) {
                    out.add(new float[]{cx, cz});
                }
            }
            prevDi = di; prevDj = dj;
        }
        // Fecha no alvo exato quando ele é alcançável de verdade.
        float[] lastPt = out.isEmpty() ? new float[]{sx, sz} : out.get(out.size() - 1);
        if (pointFree(tx, tz, radius, walls)
                && segmentClearRadius(lastPt[0], lastPt[1], tx, tz,
                        radius * 0.85f, walls)) {
            out.add(new float[]{tx, tz});
        }
        return out;
    }

    private static int nearestFreeCell(float x, float z, boolean[] free,
                                       int w, int h, float minX, float minZ,
                                       float cell) {
        int best = -1;
        double bestD = Double.MAX_VALUE;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                if (!free[j * w + i]) continue;
                float cx = minX + (i + 0.5f) * cell;
                float cz = minZ + (j + 0.5f) * cell;
                double d = Math.hypot(cx - x, cz - z);
                if (d < bestD) { bestD = d; best = j * w + i; }
            }
        }
        return best;
    }

    /** Estado de navegação do monstro: rota, progresso e recuperação. */
    public static final class MonsterNav {
        private final ArrayDeque<float[]> path = new ArrayDeque<>();
        private float targetX, targetZ;
        private boolean hasTarget;
        private double bestDist = Double.MAX_VALUE;
        private double noProgress, stuckTime;
        private int recoveryStage; // 0 rota normal, 1 grade, 2 desvio
        private float detourX, detourZ;
        private double detourTime;
        private double cooldown; // depois de desistir, não recomeça já
        public int recoveries;   // quantas recuperações já fez (teste/log)

        public void setRoute(List<float[]> route, float tx, float tz,
                             float x, float z) {
            path.clear();
            if (route != null) path.addAll(route);
            targetX = tx; targetZ = tz; hasTarget = true;
            bestDist = Math.hypot(tx - x, tz - z);
            noProgress = 0; stuckTime = 0; recoveryStage = 0;
            detourTime = 0;
        }

        public void clear() {
            path.clear(); hasTarget = false; detourTime = 0;
            noProgress = 0; stuckTime = 0; recoveryStage = 0;
        }

        public boolean isEmpty() { return path.isEmpty() && detourTime <= 0; }
        public boolean hasTarget() { return hasTarget; }
        public float targetX() { return targetX; }
        public float targetZ() { return targetZ; }
        public double cooldownLeft() { return Math.max(0, cooldown); }
        public double noProgressSeconds() { return noProgress; }

        /**
         * Um passo de movimento. canGrab = perseguindo, vendo/ouvindo,
         * jogador parado e não escondido seguro: aí, se contornar não
         * resolver e ele estiver bem perto, agarra no canto em vez de
         * ficar bugado; sem canGrab, desiste (ABANDONED).
         */
        public NavResult step(double dt, float x, float z, float speed,
                              List<Box> walls, float minX, float maxX,
                              float minZ, float maxZ, boolean canGrab) {
            NavResult r = new NavResult();
            r.x = x; r.z = z;
            cooldown = Math.max(0, cooldown - dt);
            if (!hasTarget || dt <= 0) return r;
            float distTarget = (float) Math.hypot(targetX - x, targetZ - z);
            if (distTarget < 0.32f) {
                clear();
                r.event = NavEvent.ARRIVED;
                return r;
            }
            // Caminho direto livre: vai reto, sem waypoint de cômodo.
            float[] wp;
            if (detourTime > 0) {
                detourTime -= dt;
                wp = new float[]{detourX, detourZ};
                if (Math.hypot(detourX - x, detourZ - z) < 0.38f) {
                    detourTime = 0;
                    wp = null;
                }
            } else if (segmentClearRadius(x, z, targetX, targetZ,
                    MONSTER_RADIUS * 0.85f, walls)) {
                path.clear();
                wp = new float[]{targetX, targetZ};
            } else {
                wp = path.peek();
                while (wp != null
                        && Math.hypot(wp[0] - x, wp[1] - z) < 0.38f) {
                    path.poll();
                    wp = path.peek();
                }
            }
            if (wp == null) {
                // Rota acabou longe do alvo: recupera já (grade/desvio/
                // agarrar/desistir), nunca fica parado olhando.
                return recover(r, x, z, walls, minX, maxX, minZ, maxZ,
                        canGrab, distTarget);
            }
            float dx = wp[0] - x, dz = wp[1] - z;
            float d = (float) Math.hypot(dx, dz);
            if (d < 1e-4f) return r;
            r.dirX = dx / d; r.dirZ = dz / d;
            float[] np = moveCircle(x, z, r.dirX * speed * (float) dt,
                    r.dirZ * speed * (float) dt, MONSTER_RADIUS, walls);
            double moved = Math.hypot(np[0] - x, np[1] - z);
            r.x = np[0]; r.z = np[1];
            r.actualSpeed = (float) (moved / dt);
            r.moving = moved > dt * 0.30;
            if (moved < speed * dt * 0.25) stuckTime += dt;
            else stuckTime = Math.max(0, stuckTime - dt * 2);
            double newDist = Math.hypot(targetX - r.x, targetZ - r.z);
            if (newDist < bestDist - 0.12) {
                bestDist = newDist;
                noProgress = 0;
            } else {
                noProgress += dt;
            }
            if (stuckTime >= 0.55 || noProgress >= 1.25) {
                return recover(r, r.x, r.z, walls, minX, maxX, minZ, maxZ,
                        canGrab, (float) newDist);
            }
            return r;
        }

        private NavResult recover(NavResult r, float x, float z,
                                  List<Box> walls, float minX, float maxX,
                                  float minZ, float maxZ, boolean canGrab,
                                  float distTarget) {
            recoveries++;
            stuckTime = 0; noProgress = 0;
            bestDist = distTarget;
            if (recoveryStage == 0) {
                recoveryStage = 1;
                List<float[]> grid = gridPath(x, z, targetX, targetZ,
                        MONSTER_RADIUS * 0.94f, walls,
                        minX, maxX, minZ, maxZ);
                if (!grid.isEmpty()) {
                    path.clear();
                    path.addAll(grid);
                    detourTime = 0;
                    return r;
                }
                // Sem rota em grade: cai direto pro desvio lateral.
            }
            if (recoveryStage == 1) {
                recoveryStage = 2;
                float dx = targetX - x, dz = targetZ - z;
                float d = Math.max(0.001f, (float) Math.hypot(dx, dz));
                float px = -dz / d, pz = dx / d; // perpendicular
                float bestScore = -1e9f;
                float bx = x, bz = z;
                for (int side = -1; side <= 1; side += 2) {
                    float cx = x + px * 1.35f * side;
                    float cz = z + pz * 1.35f * side;
                    float score = 0;
                    if (pointFree(cx, cz, MONSTER_RADIUS, walls)) score += 3;
                    if (segmentClearRadius(x, z, cx, cz,
                            MONSTER_RADIUS * 0.85f, walls)) score += 2;
                    score -= (float) Math.hypot(targetX - cx, targetZ - cz) * 0.1f;
                    if (score > bestScore) { bestScore = score; bx = cx; bz = cz; }
                }
                detourX = bx; detourZ = bz; detourTime = 1.4;
                path.clear();
                return r;
            }
            // Contornar não resolveu: agarra no canto ou desiste.
            clear();
            cooldown = 2.5;
            r.event = canGrab && distTarget <= MONSTER_GRAB_RADIUS
                    ? NavEvent.GRAB : NavEvent.ABANDONED;
            return r;
        }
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


    // ---------- Dificuldade / opções (0.6.0: reforma do Davi) ----------
    /**
     * Quatro dificuldades: FÁCIL (aprender: setinha sempre, ele surdo e
     * lento, casa clara), MÉDIO (setinha de vez em quando, ele normal,
     * partes escuras), DIFÍCIL (breu total, ele ouve muito bem e corre
     * muito, sem orientação nenhuma) e PESADELO (lanterna 2x, velocidade
     * absurda, ouve até andando, 7 missões, casa assombrada).
     * Mesmo no Pesadelo dá pra zerar: esconderijo sem ser visto entrar
     * continua seguro, agachar continua silencioso e ele perde o rastro.
     */
    public enum Difficulty { FACIL, MEDIO, DIFICIL, PESADELO }

    public static String difficultyName(Difficulty d) {
        switch (d) {
            case FACIL: return "Fácil";
            case MEDIO: return "Médio";
            case DIFICIL: return "Difícil";
            default: return "Pesadelo";
        }
    }

    /** Descrição curta de cada dificuldade (Configurações). */
    public static String difficultyDescription(Difficulty d) {
        switch (d) {
            case FACIL:
                return "Pra aprender: setinha sempre mostrando o caminho, "
                        + "ele super surdo e lento, casa clara. 3 missões.";
            case MEDIO:
                return "Setinha só de vez em quando, ele normal, "
                        + "algumas partes escuras. 4 missões.";
            case DIFICIL:
                return "Breu total, ele ouve muito bem e corre muito. "
                        + "Sem setinha, sem luzinha. 5 missões.";
            default:
                return "Lanterna gasta 2x mais rápido, ele absurdo de "
                        + "rápido e ouve até você andando. 7 missões, "
                        + "espíritos, jumpscares e alucinações.";
        }
    }

    /**
     * Migração da preferência antiga (0=Fácil, 1=Normal, 2=Pesadelo)
     * para a nova escala (0=Fácil, 1=Médio, 2=Difícil, 3=Pesadelo).
     * Normal vira Médio e Pesadelo continua Pesadelo — nunca cai no
     * Difícil novo por acidente.
     */
    public static int migrateDifficultyPref(int saved, boolean alreadyMigrated) {
        if (alreadyMigrated) return (int) clamp(saved, 0, 3);
        switch (saved) {
            case 0: return 0; // Fácil continua Fácil
            case 2: return 3; // Pesadelo antigo continua Pesadelo
            default: return 1; // Normal (e qualquer lixo) vira Médio
        }
    }

    public static Difficulty difficultyFromPref(int pref) {
        switch ((int) clamp(pref, 0, 3)) {
            case 0: return Difficulty.FACIL;
            case 2: return Difficulty.DIFICIL;
            case 3: return Difficulty.PESADELO;
            default: return Difficulty.MEDIO;
        }
    }

    /** Quantas missões mudando no meio cada dificuldade pede. */
    public static int tasksForDifficulty(Difficulty d) {
        switch (d) {
            case FACIL: return 3;
            case DIFICIL: return 5;
            case PESADELO: return 7;
            default: return 4;
        }
    }

    // Velocidades absolutas (m/s). Jogador: agachado 1.12, andando
    // 2.35, correndo 3.9 (ver playerSpeed).
    /** Velocidade do monstro perseguindo, por dificuldade. */
    public static float monsterChaseSpeed(Difficulty d) {
        switch (d) {
            case FACIL: return 1.55f;    // bem mais lento que andar
            case DIFICIL: return 3.55f;  // muito mais que andar, quase correndo
            case PESADELO: return 4.25f; // absurda: mais que correr em linha reta
            default: return 2.85f;       // Médio: o de sempre
        }
    }

    /** Velocidade do monstro investigando um barulho. */
    public static float monsterInvestigateSpeed(Difficulty d) {
        switch (d) {
            case FACIL: return 1.10f;
            case DIFICIL: return 2.50f;
            case PESADELO: return 3.00f;
            default: return 1.90f;
        }
    }

    /** Velocidade do monstro patrulhando a casa. */
    public static float monsterPatrolSpeed(Difficulty d) {
        switch (d) {
            case FACIL: return 0.80f;
            case DIFICIL: return 1.60f;
            case PESADELO: return 2.00f;
            default: return 1.25f;
        }
    }

    /** Multiplicador de velocidade (compatibilidade/relatório). */
    public static double monsterSpeedFactor(Difficulty d) {
        return monsterChaseSpeed(d) / monsterChaseSpeed(Difficulty.MEDIO);
    }

    /**
     * Quanto tempo sem ver/ouvir até ele desistir da perseguição.
     * No Pesadelo ele é absurdo de rápido, mas perde o rastro mais
     * cedo: curva + esconderijo + silêncio continuam salvando.
     */
    public static double monsterLoseTrailSeconds(Difficulty d) {
        switch (d) {
            case FACIL: return 3.5;
            case DIFICIL: return 6.0;
            case PESADELO: return 4.5;
            default: return 6.0;
        }
    }

    /**
     * Multiplicador do ouvido da entidade sobre a sensibilidade do
     * jogador (limiares de classify dividem por isto). Fácil é super
     * surdo: só barulho muito alto passa. Difícil/Pesadelo ouvem
     * sussurro fraco. Valores com sensibilidade do jogador = 1:
     * sussurro a partir de ~22 / 10 / 6,5 / 5,3 dB relativos e
     * barulho alto a partir de ~44 / 20 / 12,9 / 10,5 dB.
     */
    public static double monsterHearingFactor(Difficulty d) {
        switch (d) {
            case FACIL: return 0.45;
            case DIFICIL: return 1.55;
            case PESADELO: return 1.90;
            default: return 1.0;
        }
    }

    /** De quantos metros ele percebe um sussurro sustentado. */
    public static double whisperHearRange(Difficulty d) {
        switch (d) {
            case FACIL: return 5;
            case DIFICIL: return 24;
            case PESADELO: return 30;
            default: return 16;
        }
    }

    /** De quantos metros um barulho alto entrega você (caçada). */
    public static double loudHearRange(Difficulty d) {
        switch (d) {
            case FACIL: return 8;   // super surdo: só muito alto E de perto
            case DIFICIL: return 40;
            case PESADELO: return 50;
            default: return 30;
        }
    }

    /** Segundos de sussurro sustentado até ele investigar. */
    public static double whisperSustainSeconds(Difficulty d) {
        switch (d) {
            case FACIL: return 1.6;
            case DIFICIL: return 0.35;
            case PESADELO: return 0.25;
            default: return 0.7;
        }
    }

    /** Segundos de barulho alto sustentado até ele caçar. */
    public static double loudSustainSeconds(Difficulty d) {
        switch (d) {
            case FACIL: return 0.35;
            case DIFICIL: return 0.06;
            case PESADELO: return 0.05;
            default: return 0.12;
        }
    }

    /**
     * Ele ouve seus PASSOS (postura), mesmo com microfone real?
     * 0 = não ouve, 1 = investiga, 2 = caça. Agachado é silencioso
     * em todas — no Pesadelo é o único jeito seguro de andar.
     */
    public static int stepHearingLevel(Difficulty d, boolean running,
                                       boolean crouched, double dist) {
        if (crouched) return 0;
        switch (d) {
            case FACIL:
                return running && dist < 4 ? 1 : 0;
            case DIFICIL:
                if (running) return dist < 16 ? 2 : dist < 24 ? 1 : 0;
                return dist < 14 ? 1 : 0; // passo normal já entrega
            case PESADELO:
                if (running) return dist < 24 ? 2 : 1;
                return dist < 20 ? 1 : 0; // ouve mesmo você andando
            default: // MÉDIO: só correr de perto chama atenção
                return running && dist < 9 ? 1 : 0;
        }
    }

    /**
     * Escuridão ambiente do shader (uDark: lua/ambiente). Fácil não é
     * escuro; Difícil/Pesadelo continuam breu assustador, mas com um
     * mínimo de luar (0.6.1, pedido do Davi: dava pra passar, o
     * problema era enxergar) pra distinguir parede, porta, móvel
     * grande e o vulto dele de perto no Moto e22.
     */
    public static double darknessFactor(Difficulty d) {
        switch (d) {
            case FACIL: return 3.2;
            case DIFICIL: return 0.62;
            case PESADELO: return 0.48;
            default: return 0.95;
        }
    }

    /** Luz ambiente base (uAmbient): Fácil claro; Difícil/Pesadelo
     *  escuros, mas acima do mínimo enxergável (0.6.1). */
    public static double ambientLight(Difficulty d) {
        switch (d) {
            case FACIL: return 0.42;
            case DIFICIL: return 0.028;
            case PESADELO: return 0.019;
            default: return 0.035;
        }
    }

    /** Piso de ambiente enxergável no breu (silhueta, não casa clara). */
    public static final double MIN_VISIBLE_AMBIENT = 0.015;

    /**
     * Brilho das Configurações (0..100, padrão 50 = fator 1.0, o ponto
     * novo da 0.6.1). Cada tela é uma tela: o jogador ajusta à dele.
     */
    public static double brightnessFactor(int pref) {
        return 0.55 + clamp(pref, 0, 100) * 0.009;
    }

    /**
     * Adaptação dos olhos: 0..1 conforme os segundos seguidos no
     * escuro (lanterna apagada). Sobe devagar (~6s até o máximo) e o
     * render desfaz rápido quando a luz forte volta.
     */
    public static double eyeAdaptation(double secondsInDark) {
        return smoothstep(0.0, 6.0, secondsInDark);
    }

    /** Quanto a adaptação levanta o ambiente (só no breu). */
    public static double eyeAdaptAmbientBoost(Difficulty d) {
        switch (d) {
            case DIFICIL: return 0.018;
            case PESADELO: return 0.014;
            default: return 0.0;
        }
    }

    /**
     * Intensidade base das luminárias de teto. mode 1 = luminária que
     * funcionava; mode 0 = quebrada/piscando. Fácil: todas acesas.
     * Médio: algumas acesas, resto piscando fraco (partes escuras).
     * Difícil/Pesadelo: apagadas (só um fio de luz piscando raramente,
     * tratado no render com o valor de flicker).
     */
    public static float lampBaseIntensity(Difficulty d, int mode) {
        switch (d) {
            case FACIL: return 1.25f;
            case DIFICIL: return mode == 1 ? 0.14f : 0f;
            case PESADELO: return mode == 1 ? 0.08f : 0f;
            default: return mode == 1 ? 0.55f : 0.10f;
        }
    }

    /** Força das velas por dificuldade (breu continua enxergável perto). */
    public static float candleIntensityScale(Difficulty d) {
        switch (d) {
            case FACIL: return 1.0f;
            case DIFICIL: return 1.15f;
            case PESADELO: return 1.0f;
            default: return 0.95f;
        }
    }

    // ---------- Orientação (setinha + luzinha) por dificuldade ----------
    /** A setinha do objetivo aparece agora? */
    public static boolean objectiveArrowVisible(Difficulty d, double timeSec,
                                                double dist) {
        switch (d) {
            case FACIL:
                return dist > 1.2; // sempre orientando
            case MEDIO:
                // Só de vez em quando: 3s a cada 12s, sem distância.
                return dist > 3.2 && (timeSec % 12.0) < 3.0;
            default:
                return false; // Difícil/Pesadelo: não orienta mais
        }
    }

    /** A setinha mostra a distância em metros? (só no Fácil) */
    public static boolean objectiveArrowShowsDistance(Difficulty d) {
        return d == Difficulty.FACIL;
    }

    /** Luzinha pulsante NO objeto procurado aparece? */
    public static boolean objectiveGlowVisible(Difficulty d, double dist) {
        switch (d) {
            case FACIL:
            case MEDIO:
                return dist < 16;
            default:
                return false; // sem orientação nenhuma
        }
    }

    // ---------- Lanterna por dificuldade ----------
    /** Dreno da bateria por segundo (Pesadelo gasta 2x mais rápido). */
    public static float flashlightDrainPerSecond(Difficulty d) {
        return d == Difficulty.PESADELO ? 0.84f : 0.42f;
    }

    /** Segundos de lanterna com a bateria cheia. */
    public static double flashlightFullSeconds(Difficulty d) {
        return 100.0 / flashlightDrainPerSecond(d);
    }

    /**
     * Bot monstro cego do treino ouvindo o sobrevivente (barulho em dB
     * relativos: agachado ~3, andando ~9, correndo ~18, voz por cima).
     * 0 = não ouve, 1 = investiga, 2 = caça. Agachado é seguro sempre.
     */
    public static int botNoiseLevel(Difficulty d, double noiseDb, double dist) {
        switch (d) {
            case FACIL:
                if (noiseDb > 30 && dist < 8) return 2;
                return noiseDb > 20 && dist < 5 ? 1 : 0;
            case DIFICIL:
                if (noiseDb >= 17 && dist < 26) return 2;
                return noiseDb > 6 && dist < 20 ? 1 : 0;
            case PESADELO:
                if (noiseDb >= 17 && dist < 30) return 2;
                return noiseDb > 4 && dist < 24 ? 1 : 0;
            default:
                if (noiseDb > 11 && dist < 19) return 2;
                return noiseDb > 6 && dist < 13 ? 1 : 0;
        }
    }

    // ---------- Casa assombrada (só Pesadelo) ----------
    /** Eventos de assombração (espíritos/jumpscare/alucinação). */
    public static boolean hauntingEnabled(Difficulty d) {
        return d == Difficulty.PESADELO;
    }

    /** Intervalo entre eventos de assombração: controlado, sem bagunça. */
    public static final double HAUNT_INTERVAL_MIN = 14.0;
    public static final double HAUNT_INTERVAL_MAX = 26.0;
    /** Jumpscare do nada no máximo a cada ~70s (justo, não mata). */
    public static final double HAUNT_JUMPSCARE_MIN_GAP = 70.0;

    public enum HauntEvent {
        SPIRIT_CROSSING, FAKE_MONSTER, JUMPSCARE, WHISPER_NAME,
        WALLS_BREATHING, STEPS_BEHIND, NOTE_CHANGES
    }

    /**
     * Sorteia o próximo evento de assombração sem repetir o anterior e
     * sem jumpscare cedo demais depois do último.
     */
    public static HauntEvent pickHauntEvent(Random rnd, HauntEvent last,
                                            double secondsSinceJumpscare) {
        HauntEvent[] all = HauntEvent.values();
        for (int tries = 0; tries < 12; tries++) {
            HauntEvent e = all[rnd.nextInt(all.length)];
            if (e == last) continue;
            if (e == HauntEvent.JUMPSCARE
                    && secondsSinceJumpscare < HAUNT_JUMPSCARE_MIN_GAP) continue;
            return e;
        }
        return HauntEvent.WHISPER_NAME;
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
     * Barulho de interagir no modo sem microfone (0.6.3): chama
     * atenção de perto nas dificuldades altas, mas não é grito.
     * Antes era 13 dB e no Difícil/Pesadelo virava barulho ALTO:
     * pegar uma bateria fazia ele caçar do outro lado da casa.
     */
    public static double simInteractNoise(boolean crouched) {
        return crouched ? 4.0 : 9.0;
    }

    /**
     * Distancia em que a entidade enxerga o jogador (linha de visao livre).
     * Correr e lanterna acesa entregam; agachar protege.
     */
    public static double detectionRange(boolean running, boolean crouched,
                                        boolean flashlightOn) {
        return detectionRange(running, crouched, flashlightOn, Difficulty.MEDIO);
    }

    /** Idem, por dificuldade: Fácil enxerga menos, Pesadelo enxerga mais
     *  (mas esconderijo sem ser visto entrar continua seguro sempre). */
    public static double detectionRange(boolean running, boolean crouched,
                                        boolean flashlightOn, Difficulty d) {
        double r = 3.2;
        if (running) r += 2.6;
        if (flashlightOn) r += 1.6;
        if (crouched) r -= 1.3;
        double factor;
        switch (d) {
            case FACIL: factor = 0.70; break;
            case DIFICIL: factor = 1.25; break;
            case PESADELO: factor = 1.40; break;
            default: factor = 1.0;
        }
        return Math.max(1.1, r * factor);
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
        // 0.6.1: círculo um pouco maior e mais forte no breu.
        double outer = smoothstep(0.80, 0.95, dot);
        double hotspot = smoothstep(0.955, 0.995, dot);
        return outer * 0.85 + hotspot * 0.70;
    }

    /** Vazamento suave de luz ao redor do círculo (spill, 0.6.1):
     *  fora do círculo não é preto absoluto, é penumbra. */
    public static double flashlightSpill(double dot) {
        return smoothstep(0.35, 0.85, dot) * 0.16;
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

    /**
     * Ritmo da animação do monstro (0.6.2): avança pela velocidade real
     * e nunca congela — mesmo bloqueado ele se mexe (agarrando/farejando),
     * em vez de ficar na pose estranha de braços abertos do print.
     */
    public static double monsterAnimRate(boolean chase, double actualSpeed) {
        if (actualSpeed <= 0.05) return chase ? 2.6 : 1.4;
        return clamp(actualSpeed * 2.4, 2.0, 10.5);
    }

    /**
     * Inclinação dos braços (0.6.2): perseguindo e andando, alcança
     * alternando; perseguindo e bloqueado, agarra o ar com os dois
     * braços se mexendo no tempo; investigando parado, fareja com
     * braços baixos balançando; patrulhando, balanço leve. Nunca fixa.
     */
    public static double monsterArmTilt(boolean chase, boolean investigate,
                                        boolean moving, double phase,
                                        double t, int side) {
        if (chase && moving) return 0.95 + monsterArmSwing(phase, true) * side;
        if (chase) return 0.78 + Math.sin(t * 7.0 + side * 1.7) * 0.22;
        if (investigate && !moving) return 0.34 + Math.sin(t * 2.1 + side) * 0.12;
        if (moving) return 0.28 + monsterArmSwing(phase, false) * side;
        return 0.28 + Math.sin(t * 1.3 + side) * 0.05;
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
        if (fps < 20 && q > 0) return q - 1;
        if (fps < 26 && q > 1) return 1;
        if (fps > 38 && q < 2) return q + 1;
        return q;
    }

    /** Raio de culling de móveis por nível de qualidade (metros). */
    public static float modelCullDistance(int quality) {
        // 0.6.3: piso mais alto — móvel sumindo a 9,5 m lia como mapa
        // quebrado. Estrutura nunca entra neste culling.
        return quality <= 0 ? 11.0f : quality == 1 ? 12.5f : 14.0f;
    }

    /** Detalhe pequeno some um pouco antes, mas não na cara do jogador. */
    public static float detailCullDistance(int quality) {
        return quality <= 0 ? 7.5f : quality == 1 ? 9.5f : 14.0f;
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

