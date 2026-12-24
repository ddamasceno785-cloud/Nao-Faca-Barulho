import com.davi.naofacabarulho.House;
import com.davi.naofacabarulho.Logic;
import com.davi.naofacabarulho.MenuLayout;
import com.davi.naofacabarulho.MenuNav;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Testes SIMULADOS do núcleo (fora do aparelho, sem Android).
 * Inclui auditoria de alcançabilidade: BFS em grade pela casa inteira
 * provando que todo interagível tem posição válida de interação.
 */
public final class CoreTests {
    private static int passed, failed;

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FALHOU " + name); }
    }

    private static final float CELL = 0.25f, RADIUS = 0.32f;
    private static boolean[][] reachable;
    private static int gridW, gridH;

    private static float cellX(int i) { return House.MIN_X + 0.125f + i * CELL; }
    private static float cellZ(int j) { return House.MIN_Z + 0.125f + j * CELL; }

    private static boolean walkable(float x, float z) {
        for (Logic.Box b : House.COLLISION) {
            if (x > b.minX - RADIUS && x < b.maxX + RADIUS
                    && z > b.minZ - RADIUS && z < b.maxZ + RADIUS) return false;
        }
        return true;
    }

    private static void buildReachable() {
        gridW = (int) ((House.MAX_X - House.MIN_X) / CELL);
        gridH = (int) ((House.YARD_MAX_Z - House.MIN_Z) / CELL);
        reachable = new boolean[gridW][gridH];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        int sx = (int) ((House.SPAWN_X - House.MIN_X) / CELL);
        int sz = (int) ((House.SPAWN_Z - House.MIN_Z) / CELL);
        reachable[sx][sz] = true;
        queue.add(new int[]{sx, sz});
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            for (int[] d : dirs) {
                int nx = cur[0] + d[0], nz = cur[1] + d[1];
                if (nx < 0 || nz < 0 || nx >= gridW || nz >= gridH) continue;
                if (reachable[nx][nz]) continue;
                if (!walkable(cellX(nx), cellZ(nz))) continue;
                reachable[nx][nz] = true;
                queue.add(new int[]{nx, nz});
            }
        }
    }

    private static boolean canReachInteract(float tx, float tz) {
        for (int i = 0; i < gridW; i++) {
            for (int j = 0; j < gridH; j++) {
                if (!reachable[i][j]) continue;
                float dx = cellX(i) - tx, dz = cellZ(j) - tz;
                if (dx * dx + dz * dz <= Logic.INTERACT_RANGE * Logic.INTERACT_RANGE) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean canReachPoint(float tx, float tz, float tol) {
        for (int i = 0; i < gridW; i++) {
            for (int j = 0; j < gridH; j++) {
                if (!reachable[i][j]) continue;
                float dx = cellX(i) - tx, dz = cellZ(j) - tz;
                if (dx * dx + dz * dz <= tol * tol) return true;
            }
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        check("silêncio classifica QUIET", Logic.classify(2, 1.0) == Logic.Noise.QUIET);
        check("sussurro classifica WHISPER", Logic.classify(13, 1.0) == Logic.Noise.WHISPER);
        check("fala alta classifica LOUD", Logic.classify(26, 1.0) == Logic.Noise.LOUD);
        check("sensibilidade cruel ouve sussurro fraco",
                Logic.classify(6, 2.0) == Logic.Noise.WHISPER);
        check("sensibilidade leve perdoa fala média",
                Logic.classify(16, 0.5) == Logic.Noise.QUIET);
        check("silêncio ok abaixo do limiar", Logic.isSilenceOk(5, 1.0));
        check("silêncio quebra com sussurro", !Logic.isSilenceOk(12, 1.0));
        check("faixa de sussurro aceita som baixo", Logic.isWhisperBand(13, 1.0));
        check("faixa de sussurro rejeita grito", !Logic.isWhisperBand(30, 1.0));
        check("faixa de sussurro rejeita silêncio", !Logic.isWhisperBand(1, 1.0));

        List<Double> samples = new ArrayList<>();
        for (int i = 0; i < 50; i++) samples.add(-52.0 + (i % 5));
        samples.add(-20.0);
        double base = Logic.baselineFromSamples(samples);
        check("base de calibração perto do ambiente (" + base + ")", base > -56 && base < -46);
        check("base limitada em quarto barulhento",
                Logic.baselineFromSamples(java.util.Collections.singletonList(-10.0)) == -35.0);
        check("rms silêncio vira -90", Logic.rmsToDb(0) == -90.0);
        check("rms 0.1 vira -20 dB", Math.abs(Logic.rmsToDb(0.1) + 20) < 0.01);

        check("repertório tem pelo menos 16 tipos (" + Logic.TaskType.values().length + ")",
                Logic.TaskType.values().length >= 16);
        Random rnd = new Random(42);
        boolean tasksOk = true;
        Set<String> orders = new HashSet<>();
        Set<Logic.TaskType> seenTypes = new HashSet<>();
        for (int i = 0; i < 600; i++) {
            List<Logic.TaskType> t = Logic.drawTasks(rnd, 4, true);
            if (t.size() != 4 || new HashSet<>(t).size() != 4) tasksOk = false;
            orders.add(t.toString());
            seenTypes.addAll(t);
        }
        check("4 tarefas sempre distintas (Normal)", tasksOk);
        check("ordem das tarefas varia (" + orders.size() + " ordens)", orders.size() > 20);
        check("todos os tipos são sorteáveis",
                seenTypes.size() == Logic.TaskType.values().length);
        boolean noMicOk = true;
        for (int i = 0; i < 300; i++) {
            if (Logic.drawTasks(rnd, 5, false).contains(Logic.TaskType.WHISPER)) noMicOk = false;
        }
        check("sem microfone nunca sorteia sussurro", noMicOk);
        check("dificuldade: tarefas 3/4/5",
                Logic.tasksForDifficulty(Logic.Difficulty.FACIL) == 3
                && Logic.tasksForDifficulty(Logic.Difficulty.NORMAL) == 4
                && Logic.tasksForDifficulty(Logic.Difficulty.PESADELO) == 5);
        check("dificuldade: ele mais rápido no Pesadelo",
                Logic.monsterSpeedFactor(Logic.Difficulty.PESADELO)
                > Logic.monsterSpeedFactor(Logic.Difficulty.NORMAL)
                && Logic.monsterSpeedFactor(Logic.Difficulty.NORMAL)
                > Logic.monsterSpeedFactor(Logic.Difficulty.FACIL));
        check("dificuldade: ouve melhor no Pesadelo",
                Logic.monsterHearingFactor(Logic.Difficulty.PESADELO)
                > Logic.monsterHearingFactor(Logic.Difficulty.FACIL));
        check("dificuldade: Pesadelo mais escuro",
                Logic.darknessFactor(Logic.Difficulty.PESADELO)
                < Logic.darknessFactor(Logic.Difficulty.FACIL));
        boolean spotsOk = true;
        Set<Integer> seenSpots = new HashSet<>();
        for (int i = 0; i < 600; i++) {
            int s = Logic.drawSpot(rnd, House.KEY_SPOTS.length);
            if (s < 0 || s >= House.KEY_SPOTS.length) spotsOk = false;
            seenSpots.add(s);
        }
        check("sorteio de ponto da chave válido", spotsOk);
        check("chave pode cair em todos os pontos", seenSpots.size() == House.KEY_SPOTS.length);

        Logic.SustainedTask st = new Logic.SustainedTask(8);
        boolean doneEarly = false;
        for (int i = 0; i < 70; i++) if (st.update(true, 0.1)) doneEarly = true;
        check("silêncio de 7s não completa tarefa de 8s", !doneEarly);
        check("silêncio de 8s completa", st.update(true, 1.2));

        check("agachado é lento",
                Logic.playerSpeed(false, true) < Logic.playerSpeed(false, false));
        check("agachado não corre",
                Logic.playerSpeed(true, true) == Logic.playerSpeed(false, true));
        check("agachado faz bem menos barulho simulado",
                Logic.simNoiseFor(false, true, true) < Logic.simNoiseFor(false, false, true) / 2);
        check("correr faz muito barulho simulado",
                Logic.simNoiseFor(true, false, true) > Logic.simNoiseFor(false, false, true) * 2);
        check("parado não faz barulho", Logic.simNoiseFor(true, true, false) == 0);
        check("lanterna acesa entrega de mais longe",
                Logic.detectionRange(false, false, true)
                > Logic.detectionRange(false, false, false));
        check("agachado é detectado de menos longe",
                Logic.detectionRange(false, true, false)
                < Logic.detectionRange(false, false, false));
        check("correr é detectado de longe",
                Logic.detectionRange(true, false, false)
                > Logic.detectionRange(false, false, true));
        check("escondido sem ser visto está seguro", Logic.hiddenIsSafe(false));
        check("escondido visto entrando NÃO está seguro", !Logic.hiddenIsSafe(true));

        check("interage a 2.2m olhando pro alvo", Logic.canInteract(2.2f, 0.8f));
        check("interage encostado mesmo sem olhar", Logic.canInteract(1.0f, -1f));
        check("não interage longe demais", !Logic.canInteract(2.8f, 1f));
        check("não interage de costas a distância média", !Logic.canInteract(2.0f, -0.9f));

        check("mapa tem 16 nós (12 cômodos + quintal/galpão)", House.NODES.length == 16);
        buildReachable();
        for (int i = 0; i < House.NODES.length; i++) {
            check("cômodo alcançável a pé: " + House.ROOM_NAMES[i],
                    canReachPoint(House.NODES[i][0], House.NODES[i][1], 1.4f));
        }
        for (House.Spot s : House.KEY_SPOTS) {
            check("chave alcançável: " + s.room, canReachInteract(s.x, s.z));
        }
        for (House.Spot s : House.FUSE_SPOTS) {
            check("fusível alcançável: " + s.room, canReachInteract(s.x, s.z));
        }
        for (House.Spot s : House.BATTERY_SPOTS) {
            check("pilha alcançável: " + s.room, canReachInteract(s.x, s.z));
        }
        for (House.Spot s : House.PAGE_SPOTS) {
            check("página alcançável: " + s.room, canReachInteract(s.x, s.z));
        }
        for (int i = 0; i < House.CANDLES.length; i++) {
            check("vela " + (i + 1) + " alcançável (bug 0.2.0)",
                    canReachInteract(House.CANDLES[i][0], House.CANDLES[i][1]));
        }
        for (int i = 0; i < House.NOTES.length; i++) {
            check("bilhete " + (i + 1) + " alcançável",
                    canReachInteract(House.NOTES[i][0], House.NOTES[i][1]));
        }
        for (int i = 0; i < House.WINDOWS.length; i++) {
            check("janela " + (i + 1) + " alcançável",
                    canReachInteract(House.WINDOWS[i][0], House.WINDOWS[i][1]));
        }
        check("TV alcançável", canReachInteract(House.TV_SPOT.x, House.TV_SPOT.z));
        check("disjuntor alcançável",
                canReachInteract(House.BREAKER_SPOT.x, House.BREAKER_SPOT.z));
        check("ursinho alcançável", canReachInteract(House.TOY_PICKUP.x, House.TOY_PICKUP.z));
        check("tapete do parquinho alcançável",
                canReachInteract(House.TOY_DROP.x, House.TOY_DROP.z));
        check("porta de saída alcançável", canReachInteract(House.EXIT_X, House.EXIT_Z));
        for (House.HideSpot h : House.HIDE_SPOTS) {
            check("esconderijo alcançável: " + h.name, canReachInteract(h.exitX, h.exitZ));
            check("saída do esconderijo livre: " + h.name, walkable(h.exitX, h.exitZ));
        }

        float[] p = Logic.moveCircle(-9.75f, 8.7f, 0f, -3f, RADIUS, House.COLLISION);
        check("anda pra norte na sala", p[1] < 6.5f);
        p = Logic.moveCircle(-9.75f, 9.0f, 0f, 2f, RADIUS, House.COLLISION);
        check("parede sul segura", p[1] < House.MAX_Z && p[1] > 9.2f);
        boolean doorsOk = true;
        float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
        float[] rows = {-6.7f, 0f, 6.7f};
        for (float z : new float[]{-3.35f, 3.35f}) {
            for (float x : cols) {
                float[] q = {x, z - 1.6f};
                for (int i = 0; i < 40; i++) {
                    q = Logic.moveCircle(q[0], q[1], 0f, 0.08f, RADIUS, House.COLLISION);
                }
                if (q[1] < z + 1.2f) doorsOk = false;
            }
        }
        for (float x : new float[]{-6.5f, 0f, 6.5f}) {
            for (float z : rows) {
                float[] q = {x - 1.6f, z};
                for (int i = 0; i < 40; i++) {
                    q = Logic.moveCircle(q[0], q[1], 0.08f, 0f, RADIUS, House.COLLISION);
                }
                if (q[0] < x + 1.2f) doorsOk = false;
            }
        }
        check("todas as 17 portas internas atravessáveis (voltas de fuga)", doorsOk);
        check("parede bloqueia visão",
                Logic.segmentBlocked(-9.75f, 6.7f, -8.0f, 0f, House.LOS_BLOCKERS));
        check("mesmo cômodo visão livre",
                !Logic.segmentBlocked(-10.5f, 6.7f, -8.5f, 6.7f, House.LOS_BLOCKERS));

        boolean graphOk = true;
        for (int a = 0; a < House.NODES.length; a++) {
            for (int b = 0; b < House.NODES.length; b++) {
                List<Integer> path = House.path(a, b);
                if (path.isEmpty() || path.get(0) != a
                        || path.get(path.size() - 1) != b) graphOk = false;
            }
        }
        check("grafo conecta casa + quintal + galpão", graphOk);
        float mx = House.MONSTER_X, mz = House.MONSTER_Z;
        boolean monsterOk = true;
        int[] tour = {0, 3, 11, 15, 12, 8, 4, 13, 7, 2, 14, 10, 5, 1, 9, 6, 15, 8};
        for (int target : tour) {
            List<Integer> path = House.path(House.nearestNode(mx, mz), target);
            List<float[]> waypoints = new ArrayList<>();
            for (int i = 0; i < path.size(); i++) {
                if (i > 0) waypoints.add(House.doorBetween(path.get(i - 1), path.get(i)));
                waypoints.add(House.NODES[path.get(i)]);
            }
            // Galpão: entra/sai pela abertura oeste (igual ao GameView).
            boolean targetShed = target == 15;
            boolean monsterShed = mx > 8.1f && mz > 12.7f && mz < 17.7f;
            if (targetShed != monsterShed) {
                // Igual ao GameView: no do galpao nao e waypoint na entrada/saida
                // (so o destino final, quando o alvo e o galpao).
                for (int i = waypoints.size() - 1; i >= 0; i--) {
                    float[] wp = waypoints.get(i);
                    boolean isShedNode = wp == House.NODES[15];
                    if (isShedNode && !(targetShed && i == waypoints.size() - 1)) {
                        waypoints.remove(i);
                    }
                }
            }
            if (monsterShed && !targetShed) {
                waypoints.add(0, new float[]{6.9f, 11.6f});
                waypoints.add(0, new float[]{6.9f, 15.2f});
            } else if (targetShed && !monsterShed) {
                waypoints.add(waypoints.size() - 1, new float[]{6.9f, 15.2f});
                waypoints.add(waypoints.size() - 2, new float[]{6.9f, 11.6f});
            }
            for (float[] wp : waypoints) {
                float tx = wp[0], tz = wp[1];
                int steps = 0;
                while (Math.hypot(tx - mx, tz - mz) > 0.55 && steps < 900) {
                    double d = Math.hypot(tx - mx, tz - mz);
                    float[] np = Logic.moveCircle(mx, mz,
                            (float) ((tx - mx) / d * 0.05),
                            (float) ((tz - mz) / d * 0.05), 0.34f, House.COLLISION);
                    if (Math.hypot(np[0] - mx, np[1] - mz) < 0.012) break;
                    mx = np[0]; mz = np[1];
                    steps++;
                }
                if (Math.hypot(tx - mx, tz - mz) > 1.6) monsterOk = false;
            }
        }
        check("monstro simulado patrulha casa+quintal+galpão sem travar", monsterOk);

        float[] d = Logic.lookDelta(120, 0);
        check("arrastar pra direita olha pra direita", d[0] < 0);
        d = Logic.lookDelta(-120, 0);
        check("arrastar pra esquerda olha pra esquerda", d[0] > 0);
        d = Logic.lookDelta(0, -120);
        check("arrastar pra cima olha pra cima", d[1] > 0);
        d = Logic.lookDelta(0, 120);
        check("arrastar pra baixo olha pra baixo", d[1] < 0);
        float[] v = Logic.joystickVector(0, 0, 100);
        check("joystick centro parado", v[0] == 0 && v[1] == 0);
        v = Logic.joystickVector(0, -200, 100);
        check("joystick pra cima = frente saturado", Math.abs(v[1] - 1) < 0.001);
        float[] knob = Logic.joystickKnob(300, 300, 100);
        check("bolinha fica dentro do círculo gigante",
                Math.hypot(knob[0], knob[1]) <= 100.01);
        check("microfone ignora som do jogo", Logic.micShouldIgnore(1000, 1500));
        check("microfone volta a ouvir depois", !Logic.micShouldIgnore(2000, 1500));
        check("nota S pra fuga rápida e silenciosa", Logic.grade(120, 0, 5).startsWith("S"));
        check("tempo formatado m:ss", Logic.formatTime(125).equals("2:05"));

        Map<String, Integer> modelTris = new HashMap<>();
        File bin = new File("assets/models.bin");
        check("models.bin existe", bin.exists());
        if (bin.exists()) {
            try (DataInputStream in = new DataInputStream(new FileInputStream(bin))) {
                check("models.bin magic", in.readInt() == 0x4E464231);
                int count = in.readInt();
                int totalTris = 0;
                for (int i = 0; i < count; i++) {
                    String name = in.readUTF();
                    int verts = in.readInt();
                    in.skipBytes(verts * 16);
                    modelTris.put(name, verts / 3);
                    totalTris += verts / 3;
                }
                check("pelo menos 70 modelos reais (" + count + ")", count >= 70);
                check("triângulos armazenados leves (" + totalTris + ")", totalTris < 45000);
                for (String play : new String[]{"playSlide", "playSwing", "playHorse",
                        "playSeesaw", "bedBunk", "lampSquareCeiling", "ceilingFan",
                        "bookcaseClosedDoors", "shower"}) {
                    check("modelo presente: " + play, modelTris.containsKey(play));
                }
            }
        }
        check("muitos móveis posicionados (" + House.PLACEMENTS.size() + ")",
                House.PLACEMENTS.size() >= 120);
        boolean allPlaced = true;
        for (House.ModelPlace place : House.PLACEMENTS) {
            if (!modelTris.containsKey(place.model)) allPlaced = false;
        }
        check("todo móvel posicionado existe no pacote", allPlaced);
        int worstFrameTris = 0;
        for (float[] node : House.NODES) {
            for (int dir = 0; dir < 8; dir++) {
                double fx = Math.sin(dir * Math.PI / 4), fz = -Math.cos(dir * Math.PI / 4);
                int tris = 0;
                for (House.ModelPlace place : House.PLACEMENTS) {
                    double dx = place.x - node[0], dz = place.z - node[1];
                    double dist = Math.hypot(dx, dz);
                    if (dist > Logic.modelCullDistance(2)) continue;
                    if (dist > 3.2 && (dx * fx + dz * fz) / dist < -0.45) continue;
                    tris += modelTris.getOrDefault(place.model, 0);
                }
                worstFrameTris = Math.max(worstFrameTris, tris);
            }
        }
        check("estimativa pior frame (móveis no raio de culling): "
                + worstFrameTris + " tris", worstFrameTris < 32000);
        File raw = new File("res/raw");
        File[] mp3s = raw.listFiles((dir, name) -> name.endsWith(".mp3"));
        check("pelo menos 28 sons mp3 (" + (mp3s == null ? 0 : mp3s.length) + ")",
                mp3s != null && mp3s.length >= 28);
        check("trovão CC0 presente", new File("res/raw/thunder.mp3").length() > 10000);
        check("chuva CC0 presente", new File("res/raw/rain.mp3").length() > 10000);
        boolean soundsOk = mp3s != null;
        if (mp3s != null) for (File f : mp3s) if (f.length() < 1000) soundsOk = false;
        check("sons com tamanho válido", soundsOk);

        // ---- 0.4.0: mira central ----
        check("mira centrada no alvo interage", Logic.aimEligible(2.2f, 0.99f, false));
        check("mira fora do alvo pequeno nao interage",
                !Logic.aimEligible(2.2f, 0.5f, false));
        check("alvo grande encostado tem fallback",
                Logic.aimEligible(1.8f, 0.6f, true));
        check("encostado sempre interage (anti-bug vela/urso)",
                Logic.aimEligible(1.0f, -1f, false));
        check("longe demais nem mirando", !Logic.aimEligible(3.0f, 1f, true));
        check("urso mirado vence bilhete perto fora da mira",
                Logic.aimScore(2.0f, 0.99f, 3.4f) > Logic.aimScore(1.2f, 0.4f, 1f));
        check("centro da mira vence alvo mais perto torto",
                Logic.aimScore(2.4f, 0.99f, 1f) > Logic.aimScore(1.3f, 0.86f, 1f));

        // ---- 0.4.0: completude de TODAS as tarefas ----
        for (Logic.TaskType t : Logic.TaskType.values()) {
            Logic.TaskCounter counter = new Logic.TaskCounter(t);
            boolean early = false;
            for (int i = 0; i < Logic.taskActionsNeeded(t) - 1; i++) {
                if (counter.act()) early = true;
            }
            check("tarefa completável de ponta a ponta: " + t,
                    !early && counter.act() && counter.complete());
        }
        Logic.TaskCounter bear = new Logic.TaskCounter(Logic.TaskType.TOY);
        check("urso: pegar nao completa, deixar no tapete completa",
                !bear.act() && bear.act());
        check("velas suficientes e alcançáveis",
                House.CANDLES.length >= Logic.CANDLES_NEEDED);
        check("páginas suficientes", House.PAGE_SPOTS.length >= Logic.PAGES_NEEDED);
        check("janelas suficientes", House.WINDOWS.length >= Logic.WINDOWS_NEEDED);
        Logic.SustainedTask whisperTask = new Logic.SustainedTask(2.5);
        boolean whisperDone = false;
        for (int i = 0; i < 30; i++) whisperDone = whisperTask.update(true, 0.1);
        check("tarefa sussurro completa sustentando", whisperDone);
        Logic.SustainedTask hideTask = new Logic.SustainedTask(6);
        boolean hideDone = false;
        for (int i = 0; i < 65; i++) hideDone = hideTask.update(true, 0.1);
        check("tarefa esconder completa sustentando", hideDone);

        // ---- 0.4.0: baterias + lanterna ----
        check("baterias espalhadas (casa+quintal): " + House.BATTERY_SPOTS.length,
                House.BATTERY_SPOTS.length >= 10);
        boolean batteryInYard = false;
        for (House.Spot s : House.BATTERY_SPOTS) if (s.z > House.MAX_Z) batteryInYard = true;
        check("tem bateria no quintal", batteryInYard);
        check("pegar bateria recarrega +65", Logic.batteryAfterPickup(20f) == 85f);
        check("recarga nao passa de 100", Logic.batteryAfterPickup(80f) == 100f);
        check("circulo da lanterna: centro forte", Logic.flashlightCone(1.0) > 1.2);
        check("circulo da lanterna: borda suave menor",
                Logic.flashlightCone(0.92) < Logic.flashlightCone(1.0) * 0.6);
        check("fora do circulo fica escuro", Logic.flashlightCone(0.5) < 0.01);
        float rayWall = Logic.rayHitDistance(-11.5f, 6.7f, 0f, -1f, 16f,
                House.LOS_BLOCKERS);
        check("luz da lanterna para na parede (" + rayWall + "m)",
                rayWall > 1f && rayWall < 8f);
        float rayOpen = Logic.rayHitDistance(-3.25f, 14.6f, 0f, 1f, 16f,
                House.LOS_BLOCKERS);
        check("no quintal a luz alcanca a cerca (" + rayOpen + "m)", rayOpen > 3f);

        // ---- 0.4.0: quintal, portas dos fundos, animacao, trovao ----
        boolean backDoorsOk = true;
        for (float doorX : new float[]{-3.25f, 9.75f}) {
            float[] q = {doorX, House.MAX_Z - 1.6f};
            for (int i = 0; i < 40; i++) {
                q = Logic.moveCircle(q[0], q[1], 0f, 0.08f, RADIUS, House.COLLISION);
            }
            if (q[1] < House.MAX_Z + 1.2f) backDoorsOk = false;
        }
        check("portas dos fundos levam ao quintal", backDoorsOk);
        check("quintal alcançável a pé", canReachPoint(-3.25f, 14.6f, 1.4f));
        check("galpão alcançável a pé", canReachPoint(9.75f, 14.6f, 1.4f));
        float[] bd = House.doorBetween(9, 13);
        check("doorBetween casa->quintal e a porta dos fundos",
                Math.abs(bd[1] - House.MAX_Z) < 0.01f);
        check("braços do monstro alternam ao andar",
                Logic.monsterArmSwing(1.57, false) > 0.3
                && Logic.monsterArmSwing(4.71, false) < -0.3);
        check("perseguição balança mais agressivo",
                Math.abs(Logic.monsterArmSwing(1.57, true))
                > Math.abs(Logic.monsterArmSwing(1.57, false)));
        check("corpo do monstro sobe e desce andando",
                Logic.monsterBob(1.57, true) > 0.05
                && Logic.monsterBob(0, true) < 0.01);
        check("investigando vira a cabeça (farejando)",
                Math.abs(Logic.monsterHeadTilt(0.83, true))
                > Math.abs(Logic.monsterHeadTilt(0.83, false)) * 2);
        long thunderStart = 100000L;
        check("microfone ignora o trovão inteiro (4,2s)",
                Logic.micShouldIgnore(thunderStart + 4000, thunderStart + 4200)
                && !Logic.micShouldIgnore(thunderStart + 4300, thunderStart + 4200));
        check("logo oficial guardada no projeto",
                new File("assets-src/logo.png").length() > 100000);
        check("0.5.1: capa fora do jogo (sem logo_menu no APK)",
                !new File("res/drawable-nodpi/logo_menu.webp").exists());
        check("ícone adaptativo da logo existe",
                new File("res/mipmap-anydpi-v26/ic_launcher.xml").exists()
                && new File("res/mipmap-xxxhdpi/ic_launcher_foreground.webp")
                        .length() > 10000);

        // ---- 0.5.0: tarefas novas alcançáveis ----
        for (House.Spot sp : House.PHOTO_SPOTS) {
            check("foto alcançável: " + sp.room, canReachInteract(sp.x, sp.z));
        }
        for (int i = 0; i < House.ALTAR_CANDLES.length; i++) {
            check("vela do altar alcançável " + (i + 1),
                    canReachInteract(House.ALTAR_CANDLES[i][0], House.ALTAR_CANDLES[i][1]));
        }
        check("portão do quintal alcançável",
                canReachInteract(House.GATE_SPOT.x, House.GATE_SPOT.z));
        check("gerador alcançável",
                canReachInteract(House.GENERATOR_SPOT.x, House.GENERATOR_SPOT.z));
        check("chave do galpão alcançável",
                canReachInteract(House.SHED_KEY_SPOT.x, House.SHED_KEY_SPOT.z));
        check("porta do galpão alcançável",
                canReachInteract(House.SHED_DOOR_SPOT.x, House.SHED_DOOR_SPOT.z));
        check("espelho alcançável",
                canReachInteract(House.MIRROR_SPOT.x, House.MIRROR_SPOT.z));
        for (House.Spot sp : House.YARD_PAGE_SPOTS) {
            check("página do quintal alcançável", canReachInteract(sp.x, sp.z));
        }
        for (House.Spot sp : House.CAN_SPOTS) {
            check("lata alcançável: " + sp.room, canReachInteract(sp.x, sp.z));
        }
        for (int i = 0; i < House.DOLL_SPOTS.length; i++) {
            check("boneca alcançável no ponto " + (i + 1),
                    canReachInteract(House.DOLL_SPOTS[i][0], House.DOLL_SPOTS[i][1]));
        }
        check("altar alcançável (entregar boneca)",
                canReachInteract(House.ALTAR_SPOT.x, House.ALTAR_SPOT.z));
        check("fotos suficientes", House.PHOTO_SPOTS.length >= Logic.PHOTOS_NEEDED);
        check("velas do altar suficientes",
                House.ALTAR_CANDLES.length >= Logic.ALTAR_NEEDED);
        check("páginas do quintal suficientes",
                House.YARD_PAGE_SPOTS.length >= Logic.YARD_PAGES_NEEDED);
        boolean noMicMirrorOk = true;
        for (int i = 0; i < 200; i++) {
            if (Logic.drawTasks(rnd, 5, false).contains(Logic.TaskType.WHISPER)) {
                noMicMirrorOk = false;
            }
        }
        check("sem mic: sussurro fora, resto do repertório dentro", noMicMirrorOk);

        // ---- 0.5.0: luz no objeto, sem coluna; mira limpa ----
        check("brilho do objetivo pulsa",
                Logic.objectiveGlow(0.46, 3) > Logic.objectiveGlow(1.38, 3));
        check("brilho do objetivo mais forte de perto",
                Logic.objectiveGlow(0.46, 2) > Logic.objectiveGlow(0.46, 13));
        check("brilho do objetivo nunca some de longe",
                Logic.objectiveGlow(0.46, 30) > 0.05);
        check("objetivo na frente = bearing 0",
                Math.abs(Logic.objectiveBearingDeg(0, 0, 0, 0, -5)) < 1);
        check("objetivo atrás = bearing 180",
                Math.abs(Math.abs(Logic.objectiveBearingDeg(0, 0, 0, 0, 5)) - 180) < 1);
        double right = Logic.objectiveBearingDeg(0, 0, 0, 5, 0);
        check("objetivo à direita = bearing positivo (" + right + ")",
                right > 80 && right < 100);
        String gameSrc = new String(java.nio.file.Files.readAllBytes(
                new File("src/com/davi/naofacabarulho/GameView.java").toPath()),
                "UTF-8");
        check("coluna de objetivo removida do código",
                !gameSrc.contains("objectiveMarker"));
        check("poeira/bolinhas da mira removidas",
                !gameSrc.contains("Poeira dançando"));
        String hudSrc = new String(java.nio.file.Files.readAllBytes(
                new File("src/com/davi/naofacabarulho/HudView.java").toPath()),
                "UTF-8");
        int labelDraws = hudSrc.split("game\\.interactLabel", -1).length - 1;
        check("rótulo da ação desenhado uma vez só (" + labelDraws + " refs)",
                labelDraws <= 3);

        // ---- 0.5.0: otimização / governador ----
        check("governador cai pra Leve com FPS baixo",
                Logic.governedQuality(2, 18, true) == 1
                && Logic.governedQuality(1, 18, true) == 0);
        check("governador segura no meio com FPS ok",
                Logic.governedQuality(1, 30, true) == 1);
        check("governador sobe só com folga",
                Logic.governedQuality(1, 40, true) == 2
                && Logic.governedQuality(0, 40, true) == 1);
        check("qualidade manual não é mexida pelo governador",
                Logic.governedQuality(2, 10, false) == 2);
        check("culling Leve < Média < Normal",
                Logic.modelCullDistance(0) < Logic.modelCullDistance(1)
                && Logic.modelCullDistance(1) < Logic.modelCullDistance(2));
        check("culling Normal menor que o da 0.4.0 (14.5m)",
                Logic.modelCullDistance(2) < 14.5f);
        System.out.println("INFO caixas estáticas: " + House.STATIC.size()
                + ", móveis posicionados: " + House.PLACEMENTS.size()
                + ", pior frame móveis (culling 0.5.0): " + worstFrameTris + " tris");

        // ---- 0.5.1: menu profissional sem capa ----
        String[] mainBtns = MenuNav.mainButtons();
        check("menu principal só tem JOGAR e CRÉDITOS",
                mainBtns.length == 2 && mainBtns[0].equals("JOGAR")
                && mainBtns[1].equals("CRÉDITOS"));
        check("engrenagem de configurações no menu principal",
                MenuNav.mainHasSettingsGear());
        String[] modes = MenuNav.modeButtons();
        check("JOGAR abre Sobrevivência/Multiplayer/Treino/Como jogar",
                modes.length == 4 && modes[0].startsWith("Sobreviv")
                && modes[1].startsWith("Multiplayer")
                && modes[2].startsWith("Treino")
                && modes[3].equals("Como jogar"));
        String settings = String.join("|", MenuNav.settingsItems());
        check("configurações reúnem dificuldade/microfone/sensibilidade/"
                + "volume/câmera/balanço/qualidade/FPS/melhor fuga",
                settings.contains("Dificuldade")
                && settings.contains("Microfone real")
                && settings.contains("Sensibilidade")
                && settings.contains("Volume")
                && settings.contains("Inverter câmera")
                && settings.contains("balanço")
                && settings.contains("Qualidade")
                && settings.contains("FPS")
                && settings.contains("Melhor fuga"));
        check("voltar: multiplayer/treino/como jogar -> modos",
                MenuNav.backTarget(MenuNav.Screen.MULTIPLAYER) == MenuNav.Screen.MODES
                && MenuNav.backTarget(MenuNav.Screen.TRAIN) == MenuNav.Screen.MODES
                && MenuNav.backTarget(MenuNav.Screen.HOW) == MenuNav.Screen.MODES);
        check("voltar: modos/configurações/créditos -> principal",
                MenuNav.backTarget(MenuNav.Screen.MODES) == MenuNav.Screen.MAIN
                && MenuNav.backTarget(MenuNav.Screen.SETTINGS) == MenuNav.Screen.MAIN
                && MenuNav.backTarget(MenuNav.Screen.CREDITS) == MenuNav.Screen.MAIN);
        String mainSrc = new String(java.nio.file.Files.readAllBytes(
                new File("src/com/davi/naofacabarulho/MainActivity.java").toPath()),
                "UTF-8");
        String splash = new String(java.nio.file.Files.readAllBytes(
                new File("res/drawable/splash.xml").toPath()), "UTF-8");
        check("capa/logo não é exibida no menu, splash nem tela final",
                !mainSrc.contains("logo_menu") && !splash.contains("logo_menu")
                && !new File("res/drawable-nodpi/logo_menu.webp").exists());
        check("menu principal no código só cria JOGAR e CRÉDITOS",
                mainSrc.contains("btn(\"JOGAR\"")
                && mainSrc.contains("btn(\"CRÉDITOS\"")
                && mainSrc.contains("setContentDescription(\"Configurações\")"));
        check("configurações salvam nas mesmas preferências de antes",
                mainSrc.contains("putBoolean(\"micMode\"")
                && mainSrc.contains("putInt(\"diff\"")
                && mainSrc.contains("putInt(\"sens\"")
                && mainSrc.contains("putInt(\"volume\"")
                && mainSrc.contains("putBoolean(\"invert\"")
                && mainSrc.contains("putBoolean(\"reduceBob\"")
                && mainSrc.contains("putInt(\"qualityMode\"")
                && mainSrc.contains("putBoolean(\"showFps\""));
        check("cena do menu usa o monstro do jogo (addMonster no IDLE)",
                gameSrc.contains("menuHeadTurn") && gameSrc.contains("menuLightning"));

        // ---- 0.5.2: título inteiro, cena visível, som macabro ----
        // Resoluções/aspectos reais de celular landscape + quadradas,
        // densidades e fontes do usuário variadas: título NUNCA quebra.
        int[][] screens = {{1600, 720}, {1920, 1080}, {1280, 720},
                {2400, 1080}, {800, 480}, {1024, 768}, {1080, 1080},
                {720, 1280}};
        float[] densities = {1.5f, 2.625f, 2.0f, 2.75f, 1.0f, 1.33f, 2.0f, 2.0f};
        boolean allFit = true, allInside = true, allImposing = true;
        for (int i = 0; i < screens.length; i++) {
            for (float fontScale : new float[]{0.85f, 1.0f, 1.3f}) {
                MenuLayout ml = MenuLayout.compute(screens[i][0], screens[i][1],
                        densities[i], fontScale);
                allFit &= ml.titleFits();
                allInside &= ml.marginPx + ml.titleColWidthPx <= screens[i][0]
                        && ml.buttonWidthPx <= screens[i][0]
                        && ml.panelWidthPx <= screens[i][0];
                // Título imponente nas telas landscape de celular.
                if (screens[i][0] > screens[i][1]) {
                    allImposing &= ml.titleTextPx >= screens[i][1] * 0.07f;
                }
            }
        }
        check("0.5.2: título inteiro (sem quebrar palavra) em 8 telas x 3 fontes",
                allFit);
        check("0.5.2: coluna/botões/painel dentro da tela em todos os aspectos",
                allInside);
        check("0.5.2: título imponente no landscape (>=7% da altura)",
                allImposing);
        check("0.5.2: título em linhas controladas NÃO FAÇA / BARULHO",
                MenuLayout.TITLE_LINES.length == 2
                && MenuLayout.TITLE_LINES[0].equals("NÃO FAÇA")
                && MenuLayout.TITLE_LINES[1].equals("BARULHO")
                && MenuLayout.SUBTITLE.contains("Escape em silêncio"));
        check("0.5.2: menu usa largura explícita + linha única + ajuste de fonte",
                mainSrc.contains("layout.titleColWidthPx")
                && mainSrc.contains("setSingleLine(true)")
                && mainSrc.contains("fitTextPx")
                && mainSrc.contains("versão 0.5.3"));
        String soundSrc = new String(java.nio.file.Files.readAllBytes(
                new File("src/com/davi/naofacabarulho/SoundFx.java").toPath()),
                "UTF-8");
        check("0.5.2: som macabro do menu em loop, volume das opções, para no jogo",
                new File("res/raw/menu_theme.mp3").exists()
                && new File("res/raw/menu_theme.mp3").length() > 100000
                && soundSrc.contains("R.raw.menu_theme")
                && soundSrc.contains("setLooping(true)")
                && soundSrc.contains("menuMusicVolume")
                && soundSrc.contains("stopMenuMusic")
                && gameSrc.contains("sounds.startMenuMusic()")
                && mainSrc.contains("onUserInteraction"));
        check("0.5.3: menu escuro, só os olhos vermelhos do monstro",
                gameSrc.contains("uMenuEyes")
                && gameSrc.contains("menuEyeGlow")
                && gameSrc.contains("menu ? 0.35f")
                && gameSrc.contains("light*=1.0-uMenu*0.94")
                && gameSrc.contains("emissive>1.2 ? emissive*uMenuEyes")
                && !gameSrc.contains("menuKey")
                && !gameSrc.contains("menu ? 2.1f")
                && gameSrc.contains("1.18f, false"));
        check("0.5.3: sem luz local/vela forte no menu, relâmpago mantido",
                gameSrc.contains("menu ? 0.10f")
                && gameSrc.contains("menuLightning(menuT)")
                && gameSrc.contains("Sem luz local no monstro do menu"));

        System.out.println("\n" + passed + " passaram, " + failed + " falharam (simulados)");
        if (failed > 0) System.exit(1);
    }
}
