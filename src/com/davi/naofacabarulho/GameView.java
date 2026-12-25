package com.davi.naofacabarulho;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.opengles.GL10;

/**
 * Jogo em primeira pessoa (0.5.0): casa grande + quintal noturno,
 * mira central, lanterna de círculo luminoso, baterias espalhadas,
 * jogador, agachar, esconderijos, jumpscare, monstro que ouve o
 * microfone real e tarefas que mudam no meio da partida.
 */
public final class GameView extends GLSurfaceView implements GLSurfaceView.Renderer {

    public enum State { IDLE, CALIBRATING, PLAYING, WIN, CAUGHT }
    public enum PlayMode { SINGLE, MP_HOST, MP_CLIENT, TRAIN_MONSTER, TRAIN_SURVIVOR }

    /** Outro jogador (LAN ou bot) para renderizar/sincronizar. */
    public static final class RemotePlayer {
        public int id; public String name = "?"; public boolean monster;
        public float x, z, yaw, phase, noiseDb;
        public boolean moving, crouched, flashlight, hidden, captured, escaped, connected = true;
        public double lastSeen;
    }
    private static final class Wave {
        double bearing, intensity, age;
        Wave(double b, double i) { bearing = b; intensity = i; }
    }
    public enum MonsterMode { PATROL, INVESTIGATE, CHASE }

    public interface Listener {
        void onGameEnd(boolean win, double seconds, int heard, double maxRelDb, String grade);
        void onCaughtVibrate();
    }

    // ---- entrada (thread de UI escreve, thread de render le) ----
    public volatile float joyX, joyY;
    public volatile boolean runHeld;
    private volatile boolean interactQueued, crouchQueued, flashQueued;
    private float lookDx, lookDy;

    // ---- estado público para o HUD ----
    public volatile State state = State.IDLE;
    public volatile boolean paused;
    public volatile boolean micMode = true;
    public volatile double timeSec;
    public volatile double calibrationLeft;
    public volatile double relDbNow;
    public volatile Logic.Noise noiseNow = Logic.Noise.QUIET;
    public volatile int heardCount;
    public volatile double maxRelDb;
    public volatile boolean hasKey;
    public volatile int tasksDone, tasksTotal = 4;
    public volatile String taskText = "";
    public volatile String interactLabel = "";
    public volatile String messageTitle = "";
    public volatile String messageBody = "";
    public volatile long messageUntilMs;
    public volatile MonsterMode monsterMode = MonsterMode.PATROL;
    public volatile float monsterDist = 99f;
    public volatile double taskProgress = -1;
    public volatile boolean crouched, hidden, flashlightOn = true;
    public volatile float battery = 100f;
    public volatile boolean crosshairHot;
    public volatile int batteriesGot;
    public volatile boolean carryingToy;
    public volatile long messageAtMs;
    public volatile float scareFlash; // 0..1 durante o jumpscare
    public volatile int fpsNow;
    public volatile boolean showFps;
    public volatile float objectiveBearingDeg = Float.NaN;
    public volatile float objectiveDist = -1f;
    public volatile boolean objectiveArrowVisible;
    public volatile boolean objectiveArrowDistance;
    public volatile int qualityLevel = 2; // 0 Leve, 1 Média, 2 Normal
    /** Brilho das Configurações (0.6.1): fator aplicado só no gameplay. */
    public volatile float brightness = 1f;
    public volatile String mpStatus = "";
    public volatile boolean localMonster;
    public volatile boolean spectator;
    public volatile boolean escapedLocal;
    public volatile double sonarCooldownLeft;
    /** Ondas de barulho p/ o monstro cego: {bearingDeg, intensidade, idade01} xN. */
    public volatile float[] noiseWaves = new float[0];
    /** Nomes remotos projetados: "x01,y01,nome;x01,y01,nome". */
    public volatile String remoteLabels = "";
    public volatile String roleLabel = "";
    public volatile PlayMode playMode = PlayMode.SINGLE;

    private final MicMeter mic = new MicMeter();
    private final SoundFx sounds;
    private Listener listener;
    private double sensitivity = 1.0;
    private Logic.Difficulty difficulty = Logic.Difficulty.MEDIO;
    /** Dificuldade efetiva: no multiplayer vale o Médio pra todo
     *  mundo (justo e sincronizado); single/treino usam a escolhida. */
    private Logic.Difficulty effDiff() {
        return isMultiplayer() ? Logic.Difficulty.MEDIO : difficulty;
    }
    private boolean invertCamera, leveQuality, reduceBob;
    private double darkSeconds; // adaptação dos olhos (0.6.1)
    private boolean qualityAuto = true;
    private NetPlay.Sonar sonar = new NetPlay.Sonar(9, 1.1);
    // ---- multiplayer / treino ----
    private NetPlay net;
    private int myId;
    private final java.util.Map<Integer, RemotePlayer> remotes =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Integer> capturedIds =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private final java.util.Set<Integer> escapedIds =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private int survivorsTotal = 1;
    private double snapshotTimer, noiseSendTimer, worldTimer, ackTimer;
    private int eventSeq;
    private final java.util.Map<Integer, String[]> pendingEvents =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Integer> seenEvents =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private boolean claimSent;
    private final java.util.List<Wave> waves = new ArrayList<>();
    private double waveSoundTimer;
    // bot sobrevivente (treino de monstro)
    private final RemotePlayer botSurvivor = new RemotePlayer();
    private final ArrayDeque<float[]> botPath = new ArrayDeque<>();
    private double botNoiseTimer, botTaskTimer, botHideTimer;
    private int botTasks;
    // bot monstro cego (treino de sobrevivente)
    private double botSonarTimer = 14, botHearCooldown;
    private float lastNoiseX, lastNoiseZ;
    private boolean mpEnded;
    private int toyCarrierId = -1, dollCarrierId = -1;
    public boolean isMultiplayer() {
        return playMode == PlayMode.MP_HOST || playMode == PlayMode.MP_CLIENT;
    }
    public boolean isTraining() {
        return playMode == PlayMode.TRAIN_MONSTER
                || playMode == PlayMode.TRAIN_SURVIVOR;
    }
    private double fpsEma = 30, governorTimer;

    // ---- mundo / jogador ----
    private float px = House.SPAWN_X, pz = House.SPAWN_Z, yaw = 0f, pitch = 0f;
    private float targetYaw, targetPitch, camRoll, lookVelYaw;
    private double monsterAnimPhase, thunderTimer = 14, lightning;
    private int dollSpot;
    private float bobPhase, stepTimer, simNoise;
    private float eyeSmooth = 1.62f;
    private House.HideSpot hideSpot;
    private boolean monsterSawEnter;

    // ---- monstro ----
    private float mx = House.MONSTER_X, mz = House.MONSTER_Z, mYaw;
    private final Logic.MonsterNav monsterNav = new Logic.MonsterNav();
    private float monsterTargetX, monsterTargetZ;
    private double loseTimer, investigateWait;
    private boolean monsterMoving;
    // 0.6.2: jogador parado encostado na parede não pode travar o
    // monstro; tempo parado + desistência temporária evitam o loop.
    private double playerStillTime, monsterGiveUpTime;
    private float lastPlayerX = Float.NaN, lastPlayerZ = Float.NaN;
    // 0.6.3 anti-telepatia: ele só sabe o ÚLTIMO ponto visto/ouvido.
    // Sem ver (cone+alcance+parede) e sem ouvir, esse ponto envelhece
    // e ele volta a patrulhar — silêncio de verdade protege.
    private float lastKnownX, lastKnownZ;
    private boolean hasLastKnown;
    private double sightSuspicion;
    private int patrolNode = -1;
    // Figura distante que some (evento de tensao justo, não mata).
    private float ghostX, ghostZ, ghostYaw;
    private double ghostUntil;

    // ---- partida / tarefas ----
    private final Random rnd = new Random();
    private long gameSeed = System.nanoTime();
    private House.Spot keySpot, fuseSpot;
    private boolean fuseVisible, fuseTaken;
    private final boolean[] batteryTaken = new boolean[House.BATTERY_SPOTS.length];
    private final boolean[] candleLit = {true, true, true, true};
    private int candlesOut;
    private final boolean[] pageTaken = new boolean[House.PAGE_SPOTS.length];
    private final boolean[] pageActive = new boolean[House.PAGE_SPOTS.length];
    private int pagesGot;
    private final boolean[] windowClosed = new boolean[House.WINDOWS.length];
    private final boolean[] windowActive = new boolean[House.WINDOWS.length];
    private int windowsDone;
    private boolean tvOn, hasToy, toyTaken, toyDropped;
    private final boolean[] photoActive = new boolean[House.PHOTO_SPOTS.length];
    private final boolean[] photoTaken = new boolean[House.PHOTO_SPOTS.length];
    private int photosGot;
    private final boolean[] altarLit = new boolean[House.ALTAR_CANDLES.length];
    private int altarGot;
    private final boolean[] curtainActive = new boolean[House.WINDOWS.length];
    private final boolean[] curtainClosed = new boolean[House.WINDOWS.length];
    private int curtainsGot;
    private final boolean[] yardPageActive = new boolean[House.YARD_PAGE_SPOTS.length];
    private final boolean[] yardPageTaken = new boolean[House.YARD_PAGE_SPOTS.length];
    private int yardPagesGot;
    private boolean gateDone, generatorDone, dollCarried, dollDelivered;
    private boolean hasShedKey, shedOpened, carryingCan, canThrown;
    private int canTakenIndex = -1;
    private float thrownCanX, thrownCanZ, thrownCanT;
    private final Random taskRnd = new Random();
    private double tvAttractTimer, lightsBoostUntil, scareTimer;
    private List<Logic.TaskType> taskQueue = new ArrayList<>();
    private Logic.TaskType currentTask;
    private Logic.SustainedTask sustained;
    private double nextTaskAt, loudSustain, whisperSustain, heardCooldown;
    private double monsterStepTimer, ambientEventTimer = 16, runTime;
    private double stepHearTimer;
    // Casa assombrada do Pesadelo (0.6.0): espíritos/alucinações.
    private double hauntTimer = 18, lastJumpscareAt = -999;
    private Logic.HauntEvent lastHaunt;
    private float spiritX, spiritZ, spiritYaw, spiritVx, spiritVz;
    private double spiritUntil, fakeMonsterUntil, hallucinationUntil;
    private float fakeMonsterX, fakeMonsterZ, fakeMonsterYaw;
    private double stepsBehindTimer; private int stepsBehindLeft;
    private boolean endNotified;

    private static final class ModelMesh {
        final FloatBuffer buffer; final int verts;
        ModelMesh(FloatBuffer b, int v) { buffer = b; verts = v; }
    }
    private final Map<String, ModelMesh> models = new HashMap<>();

    public GameView(Context ctx) {
        super(ctx);
        sounds = new SoundFx(ctx);
        loadModels(ctx);
        setEGLContextClientVersion(2);
        // 0.6.3 nitidez: MSAA 2x quando o aparelho oferece (borda
        // serrilhada lia como "baixa resolução"), com fallback seguro.
        setEGLConfigChooser(new EGLConfigChooser() {
            @Override public EGLConfig chooseConfig(EGL10 egl, EGLDisplay display) {
                int[] attribs = {
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, 2,
                    0x3040 /* EGL_RENDERABLE_TYPE */, 0x0004 /* ES2 */,
                    EGL10.EGL_NONE
                };
                EGLConfig[] configs = new EGLConfig[1];
                int[] num = new int[1];
                if (egl.eglChooseConfig(display, attribs, configs, 1, num)
                        && num[0] > 0) return configs[0];
                int[] fallback = {
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    0x3040, 0x0004, EGL10.EGL_NONE
                };
                egl.eglChooseConfig(display, fallback, configs, 1, num);
                return configs[0];
            }
        });
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
        setupMenuScene();
    }

    /** Le assets/models.bin (modelos CC0 convertidos por tools/convert_models.py). */
    private void loadModels(Context ctx) {
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(ctx.getAssets().open("models.bin")))) {
            if (in.readInt() != 0x4E464231) return;
            int count = in.readInt();
            for (int m = 0; m < count; m++) {
                String name = in.readUTF();
                int verts = in.readInt();
                float[] data = new float[verts * 10];
                for (int i = 0; i < verts; i++) {
                    data[i * 10] = in.readShort() / 1000f;
                    data[i * 10 + 1] = in.readShort() / 1000f;
                    data[i * 10 + 2] = in.readShort() / 1000f;
                    data[i * 10 + 3] = in.readShort() / 32767f;
                    data[i * 10 + 4] = in.readShort() / 32767f;
                    data[i * 10 + 5] = in.readShort() / 32767f;
                    data[i * 10 + 6] = in.readUnsignedByte() / 255f;
                    data[i * 10 + 7] = in.readUnsignedByte() / 255f;
                    data[i * 10 + 8] = in.readUnsignedByte() / 255f;
                    data[i * 10 + 9] = in.readUnsignedByte() / 255f;
                }
                FloatBuffer buf = ByteBuffer.allocateDirect(data.length * 4)
                        .order(ByteOrder.nativeOrder()).asFloatBuffer();
                buf.put(data); buf.position(0);
                models.put(name, new ModelMesh(buf, verts));
            }
        } catch (IOException ignored) {
            // Sem modelos, a casa procedural continua jogavel.
        }
    }

    public void setListener(Listener l) { listener = l; }
    public void uiClick() { sounds.click(); }
    public void setVolume(float v) { sounds.setMasterVolume(v); }
    /** mode: 0=Automática (governador), 1=Leve, 2=Normal. */
    public void setQualityMode(int mode) {
        qualityAuto = mode == 0;
        qualityLevel = mode == 1 ? 0 : 2;
        leveQuality = qualityLevel == 0;
    }
    public void setShowFps(boolean show) { showFps = show; }
    /** Brilho 0..100 das Configurações (padrão 50 = fator 1.0). */
    public void setBrightnessPref(int pref) {
        brightness = (float) Logic.brightnessFactor(pref);
    }
    public MicMeter mic() { return mic; }

    public synchronized void addLook(float dx, float dy) { lookDx += dx; lookDy += dy; }
    public void queueInteract() { interactQueued = true; }
    public void queueCrouchToggle() { crouchQueued = true; }
    public void queueFlashlightToggle() { flashQueued = true; }

    /** Cena do menu (0.5.1): a casa real do jogo, câmera lenta
     *  cinematográfica e o monstro do gameplay em destaque na porta —
     *  sem nenhuma capa/imagem gerada. */
    public void setupMenuScene() {
        px = -12.1f; pz = 8.95f; yaw = -0.62f; pitch = 0.03f;
        targetYaw = yaw; targetPitch = pitch;
        mx = -7.55f; mz = 5.15f; mYaw = 2.25f;
        monsterMode = MonsterMode.PATROL;
        monsterMoving = false;
        flashlightOn = false;
        crouched = false; hidden = false; hideSpot = null;
        scareFlash = 0f;
        for (int i = 0; i < candleLit.length; i++) candleLit[i] = true;
    }

    /** Relâmpago ocasional no menu: clarão duplo a cada ~17s. */
    static float menuLightning(double t) {
        double c = t % 17.0;
        if (c < 0.10) return 0.85f;
        if (c > 0.22 && c < 0.42) return 0.55f;
        return 0f;
    }

    /** De tempos em tempos ele vira a cabeça pra câmera do menu (0..1). */
    static float menuHeadTurn(double t) {
        double c = t % 14.0;
        if (c < 8.0 || c > 12.5) return 0f;
        double x = c < 9.2 ? (c - 8.0) / 1.2
                : c > 11.3 ? (12.5 - c) / 1.2 : 1.0;
        x = Math.max(0, Math.min(1, x));
        return (float) (x * x * (3 - 2 * x)); // smoothstep
    }

    /** Brilho dos olhos no menu escuro (0.5.3): pulso sutil e piscada
     *  ocasional — é quase a única coisa visível na tela do menu. */
    static float menuEyeGlow(double t) {
        float pulse = 0.86f + 0.14f * (float) Math.sin(t * 1.9);
        double c = t % 4.7; // pisca a cada ~4,7s, fechando por ~0,14s
        float blink = 1f;
        if (c < 0.14) blink = 0.08f + 0.92f * (float) Math.abs(c - 0.07) / 0.07f;
        return pulse * blink;
    }

    /** Som macabro do menu (trilha em loop); para ao entrar no jogo. */
    public void startMenuAmbience() { sounds.startMenuMusic(); }
    public void stopMenuAmbience() { sounds.stopMenuMusic(); }

    public void startGame(boolean useMic, double sens, Logic.Difficulty diff,
                          boolean invert, boolean leve, float volume) {
        startGame(useMic, sens, diff, invert, leve, volume, false);
    }

    public void startGame(boolean useMic, double sens, Logic.Difficulty diff,
                          boolean invert, boolean leve, float volume,
                          boolean reduceBobOpt) {
        playMode = PlayMode.SINGLE;
        localMonster = false;
        gameSeed = System.nanoTime();
        startInternal(useMic, sens, diff, invert, leve, volume, reduceBobOpt);
    }

    /** Treino solo com bot: asMonster=true joga de monstro cego. */
    public void startTraining(boolean asMonster, boolean useMic, double sens,
                              Logic.Difficulty diff, boolean invert,
                              boolean leve, float volume, boolean reduceBobOpt) {
        playMode = asMonster ? PlayMode.TRAIN_MONSTER : PlayMode.TRAIN_SURVIVOR;
        localMonster = asMonster;
        gameSeed = System.nanoTime();
        startInternal(useMic, sens, diff, invert, leve, volume, reduceBobOpt);
    }

    /** Multiplayer LAN: chamado quando a sala começa (host ou cliente). */
    public void startMultiplayer(NetPlay netPlay, long seed, int id,
                                 NetPlay.Role role,
                                 java.util.List<NetPlay.PlayerInfo> players,
                                 boolean useMic, double sens,
                                 Logic.Difficulty diff, boolean invert,
                                 boolean leve, float volume,
                                 boolean reduceBobOpt) {
        net = netPlay;
        myId = id;
        gameSeed = seed;
        localMonster = role == NetPlay.Role.MONSTER;
        playMode = netPlay.isHost() ? PlayMode.MP_HOST : PlayMode.MP_CLIENT;
        remotes.clear();
        survivorsTotal = 0;
        for (NetPlay.PlayerInfo pi : players) {
            if (pi.role == NetPlay.Role.SURVIVOR) survivorsTotal++;
            if (pi.id == id) continue;
            RemotePlayer rp = new RemotePlayer();
            rp.id = pi.id; rp.name = pi.name;
            rp.monster = pi.role == NetPlay.Role.MONSTER;
            float[] sp = spawnFor(pi.id, rp.monster);
            rp.x = sp[0]; rp.z = sp[1];
            remotes.put(pi.id, rp);
        }
        if (survivorsTotal < 1) survivorsTotal = 1;
        startInternal(useMic, sens, diff, invert, leve, volume, reduceBobOpt);
    }

    private float[] spawnFor(int id, boolean monster) {
        if (monster) return new float[]{House.MONSTER_X, House.MONSTER_Z};
        float[][] spots = {{-9.75f, 8.7f}, {-11.5f, 8.7f}, {-8.0f, 8.7f},
                {-9.75f, 6.2f}, {-11.5f, 6.2f}};
        return spots[Math.abs(id) % spots.length];
    }

    public void leaveMultiplayer() {
        if (net != null) { net.close(); net = null; }
        remotes.clear();
        playMode = PlayMode.SINGLE;
        localMonster = false;
    }

    private void startInternal(boolean useMic, double sens, Logic.Difficulty diff,
                          boolean invert, boolean leve, float volume,
                          boolean reduceBobOpt) {
        reduceBob = reduceBobOpt;
        micMode = useMic;
        sensitivity = sens;
        difficulty = diff;
        invertCamera = invert;
        // leve=true força Leve; leve=false = Automática com governador
        // (MainActivity pode chamar setQualityMode depois para Normal fixo).
        qualityAuto = !leve;
        qualityLevel = leve ? 0 : 2;
        leveQuality = leve;
        sounds.setMasterVolume(volume);
        sounds.setMuffled(false);
        float[] mySpawn = spawnFor(isMultiplayer() ? myId : 0, localMonster);
        px = mySpawn[0]; pz = mySpawn[1]; yaw = 0f; pitch = 0f;
        spectator = false; escapedLocal = false; mpEnded = false;
        capturedIds.clear(); escapedIds.clear(); seenEvents.clear();
        pendingEvents.clear(); waves.clear(); noiseWaves = new float[0];
        claimSent = false; eventSeq = 0;
        sonar = new NetPlay.Sonar(9, 1.1);
        sonarCooldownLeft = 0;
        roleLabel = localMonster ? "👹 MONSTRO CEGO"
                : isMultiplayer() || isTraining() ? "🏃 SOBREVIVENTE" : "";
        // bot sobrevivente do treino de monstro
        botSurvivor.id = 99; botSurvivor.name = "Bot";
        botSurvivor.monster = false; botSurvivor.captured = false;
        botSurvivor.escaped = false; botSurvivor.hidden = false;
        botSurvivor.x = House.SPAWN_X; botSurvivor.z = House.SPAWN_Z;
        botPath.clear(); botTasks = 0; botTaskTimer = 32; botNoiseTimer = 0;
        botHideTimer = 0; botSonarTimer = 14;
        targetYaw = 0f; targetPitch = 0f; camRoll = 0f; lookVelYaw = 0f;
        thunderTimer = 12 + rnd.nextDouble() * 14; lightning = 0;
        dollSpot = 0; batteriesGot = 0; carryingToy = false; crosshairHot = false;
        java.util.Arrays.fill(batteryTaken, false);
        eyeSmooth = 1.62f;
        mx = House.MONSTER_X; mz = House.MONSTER_Z;
        monsterMode = MonsterMode.PATROL;
        monsterNav.clear();
        playerStillTime = 0; monsterGiveUpTime = 0;
        lastPlayerX = Float.NaN; lastPlayerZ = Float.NaN;
        hasLastKnown = false; sightSuspicion = 0; patrolNode = -1;
        mYaw = 0f;
        timeSec = 0; heardCount = 0; maxRelDb = 0;
        hasKey = false; tasksDone = 0; currentTask = null; sustained = null;
        fuseVisible = false; fuseTaken = false;
        candlesOut = 0; pagesGot = 0; windowsDone = 0;
        for (int i = 0; i < candleLit.length; i++) candleLit[i] = true;
        for (int i = 0; i < pageTaken.length; i++) { pageTaken[i] = false; pageActive[i] = false; }
        for (int i = 0; i < windowClosed.length; i++) { windowClosed[i] = false; windowActive[i] = false; }
        tvOn = false; hasToy = false; toyTaken = false; toyDropped = false;
        photosGot = 0; altarGot = 0; curtainsGot = 0; yardPagesGot = 0;
        java.util.Arrays.fill(photoActive, false);
        java.util.Arrays.fill(photoTaken, false);
        java.util.Arrays.fill(altarLit, false);
        java.util.Arrays.fill(curtainActive, false);
        java.util.Arrays.fill(curtainClosed, false);
        java.util.Arrays.fill(yardPageActive, false);
        java.util.Arrays.fill(yardPageTaken, false);
        gateDone = generatorDone = dollCarried = dollDelivered = false;
        toyCarrierId = -1; dollCarrierId = -1;
        hasShedKey = shedOpened = carryingCan = canThrown = false;
        canTakenIndex = -1; thrownCanT = 0;
        crouched = false; hidden = false; hideSpot = null; monsterSawEnter = false;
        flashlightOn = !localMonster; battery = 100f;
        loudSustain = whisperSustain = heardCooldown = 0;
        ghostUntil = 0; lightsBoostUntil = 0; scareTimer = 0; scareFlash = 0f;
        endNotified = false; paused = false; simNoise = 0;
        taskRnd.setSeed(gameSeed);
        keySpot = House.KEY_SPOTS[Logic.drawSpot(taskRnd, House.KEY_SPOTS.length)];
        fuseSpot = House.FUSE_SPOTS[Logic.drawSpot(taskRnd, House.FUSE_SPOTS.length)];
        taskQueue = Logic.drawTasks(taskRnd, Logic.tasksForDifficulty(effDiff()), micMode);
        tasksTotal = taskQueue.size();
        taskText = localMonster
                ? "Capture todos antes que escapem — siga os barulhos"
                : "Ache a chave e escape pela porta da frente";
        nextTaskAt = 10.0;
        runTime = 0; monsterStepTimer = 0; ambientEventTimer = 15;
        stepHearTimer = 0; hauntTimer = 18; lastJumpscareAt = -999;
        lastHaunt = null; spiritUntil = 0; fakeMonsterUntil = 0;
        hallucinationUntil = 0; stepsBehindLeft = 0; stepsBehindTimer = 0;
        sounds.stopLoops();
        if (localMonster) {
            state = State.PLAYING;
            sounds.startAmbient();
            showMessage("Você é o monstro cego",
                    "Você não enxerga a casa.\nSiga as ondas vermelhas: é o barulho deles.\nGRITAR (sonar) revela a casa por 1s.", 7000);
        } else if (micMode) {
            mic.start();
            mic.beginCalibration();
            calibrationLeft = 3.2;
            state = State.CALIBRATING;
            showMessage("Calibrando o microfone",
                    "Fique em silêncio por 3 segundos...\nEle está aprendendo o som do seu quarto.", 3400);
        } else {
            state = State.PLAYING;
            sounds.startAmbient();
            showMessage("Modo sem microfone",
                    "Barulho simulado: correr e interagir atraem ele.\nAgachar faz quase nenhum barulho.", 5600);
        }
    }

    public void stopToIdle() {
        leaveMultiplayer();
        state = State.IDLE;
        paused = false;
        mic.stop();
        sounds.stopLoops();
        sounds.setMuffled(false);
        setupMenuScene();
    }

    public void setPaused(boolean p) {
        if (state != State.PLAYING && state != State.CALIBRATING) return;
        paused = p;
        if (isMultiplayer()) {
            // No multiplayer o mundo não para: pausa é só o menu por cima.
            if (p) showMessage("Pausado (o jogo continua!)",
                    "No multiplayer ninguém espera. Volte rápido!", 3000);
            return;
        }
        if (p) { mic.stop(); sounds.stopLoops(); }
        else {
            if (micMode) mic.start();
            if (state == State.PLAYING) sounds.startAmbient();
        }
    }

    public void releaseAll() {
        mic.stop();
        sounds.release();
    }

    private void showMessage(String title, String body, long ms) {
        messageAtMs = System.currentTimeMillis();
        messageTitle = title;
        messageBody = body;
        messageUntilMs = System.currentTimeMillis() + ms;
    }

    // ================= atualização =================
    private long lastFrameNs;

    private void update(double dt) {
        if (paused && !isMultiplayer()) return;
        if (state == State.CALIBRATING) {
            calibrationLeft -= dt;
            relDbNow = Math.max(0, mic.levelDb - mic.baselineDb);
            if (calibrationLeft <= 0) {
                mic.finishCalibration();
                state = State.PLAYING;
                sounds.startAmbient();
                sounds.notifySound();
                showMessage("Numero desconhecido",
                        "Você está na minha casa.\nAche a chave. Saia rápido.\nE não faca barulho. Eu ouco tudo.", 6000);
            }
            applyLook(dt);
            return;
        }
        if (state == State.CAUGHT) {
            // Jumpscare: ele avanca na câmera antes da tela final.
            scareTimer -= dt;
            scareFlash = (float) Math.max(0, Math.min(1, scareTimer));
            float fx = (float) -Math.sin(yaw), fz = (float) -Math.cos(yaw);
            float targetD = 0.42f;
            mx += ((px + fx * targetD) - mx) * Math.min(1f, (float) dt * 9f);
            mz += ((pz + fz * targetD) - mz) * Math.min(1f, (float) dt * 9f);
            mYaw = yaw + (float) Math.PI;
            if (scareTimer <= 0) {
                scareFlash = 0f;
                notifyEnd(false);
            }
            return;
        }
        if (state != State.PLAYING) return;

        timeSec += dt;
        if (scareFlash > 0) scareFlash = Math.max(0f, scareFlash - (float) dt * 1.6f);
        heardCooldown = Math.max(0, heardCooldown - dt);
        applyLook(dt);
        if (crouchQueued) {
            crouchQueued = false;
            if (!hidden) {
                crouched = !crouched;
                sounds.flashlightClick();
            }
        }
        if (flashQueued) {
            flashQueued = false;
            if (localMonster) fireSonar();
            else if (battery > 0.5f || flashlightOn) {
                flashlightOn = !flashlightOn;
                sounds.flashlightClick();
            }
        }
        // Adaptação dos olhos (0.6.1): no breu de lanterna apagada o
        // ambiente clareia levemente; luz forte desfaz rápido.
        if (!flashlightOn && !localMonster
                && Logic.eyeAdaptAmbientBoost(effDiff()) > 0) {
            darkSeconds = Math.min(8.0, darkSeconds + dt);
        } else {
            darkSeconds = Math.max(0.0, darkSeconds - dt * 3.0);
        }
        if (flashlightOn && !localMonster) {
            battery = Math.max(0f, battery
                    - (float) dt * Logic.flashlightDrainPerSecond(effDiff()));
            if (battery <= 0f) flashlightOn = false;
        }
        if (thrownCanT > 0) thrownCanT -= (float) dt;
        updateNoise(dt);
        updateWeather(dt);
        updateHaunting(dt);
        updatePlayer(dt);
        if (!localMonster || playMode == PlayMode.MP_HOST) updateTasks(dt);
        updateMonster(dt);
        updateMultiplayer(dt);
        updateAudio(dt);
        if (localMonster || spectator) {
            interactLabel = "";
            crosshairHot = false;
        } else {
            updateInteractLabel();
        }
        if (interactQueued) {
            interactQueued = false;
            if (localMonster) fireSonar();
            else if (!spectator) doInteract();
        }
        float dx = px - mx, dz = pz - mz;
        monsterDist = (float) Math.sqrt(dx * dx + dz * dz);
        if (playMode == PlayMode.SINGLE || playMode == PlayMode.TRAIN_SURVIVOR) {
            // 0.6.3: contato captura sempre; em perseguição consciente
            // o braço alcança 1,42 m. Parede no meio protege, e
            // esconderijo sem ser visto entrar continua seguro.
            boolean safeHidden = hidden && Logic.hiddenIsSafe(monsterSawEnter);
            boolean wallClear = !Logic.segmentBlocked(mx, mz, px, pz,
                    House.LOS_BLOCKERS);
            boolean aware = monsterMode == MonsterMode.CHASE
                    || (hidden && monsterSawEnter);
            double facing = Logic.monsterFacingDot(mx, mz, mYaw, px, pz);
            if (Logic.monsterCaptureCheck(monsterDist, safeHidden, wallClear,
                    aware, facing)) caught();
        }
        sonarCooldownLeft = sonar.cooldownLeft(timeSec);
        // ondas de barulho envelhecem e somem
        for (int i = waves.size() - 1; i >= 0; i--) {
            waves.get(i).age += dt / 1.6;
            if (waves.get(i).age >= 1) waves.remove(i);
        }
        float[] wn = new float[waves.size() * 3];
        for (int i = 0; i < waves.size(); i++) {
            wn[i * 3] = (float) waves.get(i).bearing;
            wn[i * 3 + 1] = (float) waves.get(i).intensity;
            wn[i * 3 + 2] = (float) waves.get(i).age;
        }
        noiseWaves = wn;
    }

    /** Olhar com inércia leve (câmera realista), sem inverter por padrão. */
    private void applyLook(double dt) {
        float dx, dy;
        synchronized (this) { dx = lookDx; dy = lookDy; lookDx = 0; lookDy = 0; }
        float[] d = Logic.lookDelta(dx, dy); // padrao FPS: sem inverter
        if (invertCamera) { d[0] = -d[0]; d[1] = -d[1]; }
        targetYaw += d[0];
        targetPitch = (float) Logic.clamp(targetPitch + d[1], -1.15, 1.15);
        float k = Math.min(1f, (float) dt * 16f);
        float dyaw = targetYaw - yaw;
        lookVelYaw = dyaw * k / Math.max(0.001f, (float) dt);
        yaw += dyaw * k;
        pitch += (targetPitch - pitch) * k;
        // Inclinacao sutil ao virar e ao andar de lado (roll).
        float targetRoll = (float) Logic.clamp(
                lookVelYaw * 0.012 + joyX * -0.028, -0.07, 0.07);
        camRoll += (targetRoll - camRoll) * Math.min(1f, (float) dt * 7f);
    }

    /** Trovão com relâmpago + chuva: assusta, mas não entrega pelo mic. */
    private void updateWeather(double dt) {
        lightning = Math.max(0, lightning - dt * 3.2);
        thunderTimer -= dt;
        if (thunderTimer <= 0) {
            thunderTimer = 17 + rnd.nextDouble() * 24;
            lightning = 1.0;
            sounds.thunder();
            dollSpot = (dollSpot + 1 + rnd.nextInt(3)) % 4; // a boneca muda de lugar
            if (monsterMode == MonsterMode.PATROL && effDiff() != Logic.Difficulty.FACIL
                    && rnd.nextFloat() < 0.4f) {
                sounds.whisperReverse();
            }
        }
        boolean inYard = pz > House.MAX_Z - 0.4f;
        sounds.setRain(inYard ? 0.42f : 0.16f);
    }

    private double effectiveSensitivity() {
        return sensitivity * Logic.monsterHearingFactor(effDiff());
    }

    /** Barulho que o sobrevivente faz para o monstro cego (dB relativos):
     *  voz real (mic) + passos/postura. Só o número viaja na rede. */
    private double survivorNoiseDb() {
        double move = 0;
        boolean moving = Math.abs(joyX) > 0.12 || Math.abs(joyY) > 0.12;
        if (moving && !hidden && !spectator) {
            move = crouched ? 3 : runHeld ? 18 : 9;
        }
        return Math.max(relDbNow, move);
    }

    private void updateNoise(double dt) {
        if (localMonster) {
            double strongest = 0;
            for (Wave w : waves) strongest = Math.max(strongest, w.intensity);
            relDbNow = strongest * 30;
            noiseNow = strongest > 0.55 ? Logic.Noise.LOUD
                    : strongest > 0.2 ? Logic.Noise.WHISPER : Logic.Noise.QUIET;
            return;
        }
        double rel;
        if (micMode) {
            if (Logic.micShouldIgnore(System.currentTimeMillis(), sounds.micIgnoreUntilMs)) {
                rel = 0;
            } else {
                rel = mic.levelDb - mic.baselineDb;
                double peakRel = mic.peakDb - mic.baselineDb;
                if (playMode == PlayMode.SINGLE
                        && peakRel > 32.0 / effectiveSensitivity()
                        && monsterDist < Logic.loudHearRange(difficulty)
                        && heardCooldown <= 0) {
                    heardLoud();
                }
            }
        } else {
            simNoise = (float) Math.max(0, simNoise - dt * 14);
            rel = simNoise;
        }
        relDbNow = Math.max(0, rel);
        maxRelDb = Math.max(maxRelDb, relDbNow);
        noiseNow = Logic.classify(relDbNow, effectiveSensitivity());

        if (noiseNow == Logic.Noise.LOUD) {
            loudSustain += dt;
            whisperSustain = 0;
            if (playMode == PlayMode.SINGLE
                    && loudSustain > Logic.loudSustainSeconds(difficulty)
                    && monsterDist < Logic.loudHearRange(difficulty)
                    && heardCooldown <= 0) heardLoud();
        } else if (noiseNow == Logic.Noise.WHISPER
                && playMode == PlayMode.SINGLE) {
            whisperSustain += dt;
            loudSustain = 0;
            double hearRange = Logic.whisperHearRange(difficulty);
            if (whisperSustain > Logic.whisperSustainSeconds(difficulty)
                    && monsterMode == MonsterMode.PATROL
                    && currentTask != Logic.TaskType.WHISPER
                    && monsterDist < hearRange) {
                monsterMode = MonsterMode.INVESTIGATE;
                float[] hp = Logic.heardPoint(mx, mz, px, pz, false,
                        rnd.nextDouble() * 2 - 1);
                lastKnownX = hp[0]; lastKnownZ = hp[1]; hasLastKnown = true;
                setMonsterTarget(hp[0], hp[1]);
                investigateWait = 0;
                whisperSustain = 0;
                sounds.whisper();
            }
        } else {
            loudSustain = 0;
            whisperSustain = Math.max(0, whisperSustain - dt);
        }
    }

    private void heardLoud() {
        heardCount++;
        heardCooldown = 4.0;
        loudSustain = 0;
        loseTimer = 0;
        if (hidden && Logic.hiddenIsSafe(monsterSawEnter)) {
            // Ouviu, mas não sabe onde: investiga a ÁREA aproximada do
            // som, não o esconderijo exato (0.6.3 anti-telepatia).
            monsterMode = MonsterMode.INVESTIGATE;
            float[] hp = Logic.heardPoint(mx, mz, px, pz, true,
                    rnd.nextDouble() * 2 - 1);
            lastKnownX = hp[0]; lastKnownZ = hp[1]; hasLastKnown = true;
            setMonsterTarget(hp[0], hp[1]);
            investigateWait = 0;
            showMessage("Ele ouviu!", "Mas não sabe onde você esta. Fique quieto.", 2800);
        } else {
            // Barulho alto entrega o ponto DE AGORA. Se você calar e
            // sair dali, o alvo não acompanha: é o último ponto ouvido.
            monsterMode = MonsterMode.CHASE;
            lastKnownX = px; lastKnownZ = pz; hasLastKnown = true;
            sightSuspicion = 1.0;
            setMonsterTarget(px, pz);
            showMessage("Ele ouviu você!", "Corra, agache ou se esconda.", 2600);
        }
        sounds.chaseSting();
        sounds.growl();
    }

    private void updatePlayer(double dt) {
        boolean movingInput = Math.abs(joyX) > 0.12 || Math.abs(joyY) > 0.12;
        runTime = runHeld && movingInput && !crouched
                ? runTime + dt : Math.max(0, runTime - dt * 1.5);
        if (hidden) return; // escondido: só olha pela fresta
        float jx = joyX, jy = joyY;
        float mag = (float) Math.sqrt(jx * jx + jy * jy);
        boolean moving = mag > 0.12f;
        if (moving) {
            boolean running = runHeld && !crouched;
            float speed = spectator ? 2.3f
                    : localMonster ? (crouched ? 1.55f : running ? 4.35f : 2.95f)
                    : Logic.playerSpeed(running, crouched);
            float sin = (float) Math.sin(yaw), cos = (float) Math.cos(yaw);
            float vx = (-sin * jy + cos * jx);
            float vz = (-cos * jy - sin * jx);
            float len = (float) Math.sqrt(vx * vx + vz * vz);
            if (len > 0.001f) {
                vx = vx / len * speed * Math.min(1f, mag);
                vz = vz / len * speed * Math.min(1f, mag);
                float[] np = Logic.moveCircle(px, pz, vx * (float) dt, vz * (float) dt,
                        0.32f, House.COLLISION);
                px = np[0]; pz = np[1];
            }
            bobPhase += dt * (running ? 11 : crouched ? 5 : 7.5);
            stepTimer -= dt;
            if (stepTimer <= 0) {
                stepTimer = running ? 0.30f : crouched ? 0.58f : 0.44f;
                sounds.step(running, crouched);
            }
            if (!micMode) {
                simNoise = Math.max(simNoise,
                        (float) Logic.simNoiseFor(running, crouched, true));
            }
            // Passos entregam conforme a dificuldade (0.6.0): no
            // Difícil passo normal já atrai; no Pesadelo ele ouve
            // você andando — só agachado é silencioso.
            if (playMode == PlayMode.SINGLE) {
                stepHearTimer -= dt;
                int lvl = Logic.stepHearingLevel(difficulty, running,
                        crouched, monsterDist);
                if (lvl > 0 && stepHearTimer <= 0 && !hidden) {
                    stepHearTimer = lvl == 2 ? 2.5 : 1.2;
                    if (lvl == 2 && monsterMode != MonsterMode.CHASE
                            && heardCooldown <= 0) {
                        heardLoud();
                    } else if (monsterMode == MonsterMode.PATROL
                            || monsterMode == MonsterMode.INVESTIGATE) {
                        // Passo ouvido = direção/área, não GPS (0.6.3).
                        monsterMode = MonsterMode.INVESTIGATE;
                        float[] hp = Logic.heardPoint(mx, mz, px, pz, false,
                                rnd.nextDouble() * 2 - 1);
                        lastKnownX = hp[0]; lastKnownZ = hp[1];
                        hasLastKnown = true;
                        setMonsterTarget(hp[0], hp[1]);
                        investigateWait = 0;
                    } else if (monsterMode == MonsterMode.CHASE && lvl == 2) {
                        // Correndo em perseguição: cada passo alto
                        // atualiza o último ponto ouvido (e só isso).
                        lastKnownX = px; lastKnownZ = pz; hasLastKnown = true;
                        if (dist(monsterTargetX, monsterTargetZ, px, pz) > 0.85f) {
                            setMonsterTarget(px, pz);
                        }
                        loseTimer = 0;
                    }
                }
            }
        }
    }

    // ---- tarefas que mudam no meio ----
    private void updateTasks(double dt) {
        taskProgress = -1;
        if (currentTask == null) {
            // Cliente espera o host mandar a tarefa (TASKSTART).
            if (playMode != PlayMode.MP_CLIENT
                    && tasksDone < tasksTotal && timeSec >= nextTaskAt) {
                startNextTask();
            }
            return;
        }
        // Tarefas sustentadas são do sobrevivente: host-monstro espera o
        // CLAIM de quem fez; cliente mostra progresso e reivindica.
        boolean sustainedTask = currentTask == Logic.TaskType.SILENCE
                || currentTask == Logic.TaskType.WHISPER
                || currentTask == Logic.TaskType.HIDE
                || currentTask == Logic.TaskType.MIRROR;
        if (sustainedTask && playMode == PlayMode.MP_HOST && localMonster) return;
        switch (currentTask) {
            case SILENCE: {
                boolean ok = micMode
                        ? Logic.isSilenceOk(relDbNow, sensitivity)
                        : ((Math.abs(joyX) < 0.12 && Math.abs(joyY) < 0.12 && !runHeld)
                           || crouched || hidden);
                if (sustained.update(ok, dt)) completeTask("Silêncio perfeito. Ele perdeu seu rastro.");
                else taskProgress = sustained.fraction();
                break;
            }
            case WHISPER: {
                boolean ok = Logic.isWhisperBand(relDbNow, sensitivity);
                if (sustained.update(ok, dt)) completeTask("Ele ouviu o sussurro... e gostou. Continue.");
                else taskProgress = sustained.fraction();
                break;
            }
            case HIDE: {
                if (sustained.update(hidden, dt)) {
                    completeTask("Ele passou direto. Não te achou.");
                } else taskProgress = sustained.fraction();
                break;
            }
            case FUSE:
                if (fuseTaken) completeTask("Fusível no lugar. A porta destravou um clique.");
                break;
            case CANDLES:
                taskProgress = candlesOut / 4.0;
                if (candlesOut >= 4) completeTask("Escuro total. Do jeito que ele gosta. Saia.");
                break;
            case PAGES:
                taskProgress = pagesGot / 3.0;
                if (pagesGot >= 3) completeTask("Páginas recolhidas. Não leia a última.");
                break;
            case WINDOWS:
                taskProgress = windowsDone / 3.0;
                if (windowsDone >= 3) completeTask("Janelas fechadas. Ninguem entra. Ninguem saí.");
                break;
            case TV:
                tvAttractTimer -= dt;
                if (tvAttractTimer <= 0) {
                    tvAttractTimer = 12;
                    if (playMode == PlayMode.SINGLE
                            && monsterMode == MonsterMode.PATROL) {
                        monsterMode = MonsterMode.INVESTIGATE;
                        setMonsterTarget(House.TV_SPOT.x, House.TV_SPOT.z);
                    }
                }
                break;
            case PHOTOS:
                taskProgress = photosGot / 3.0;
                if (photosGot >= 3) completeTask("Fotos recolhidas. Os rostos... sumiram das fotos.");
                break;
            case ALTAR:
                taskProgress = altarGot / 3.0;
                if (altarGot >= 3) completeTask("Velas negras acesas. A chama ficou azul. Corre.");
                break;
            case CURTAINS:
                taskProgress = curtainsGot / 3.0;
                if (curtainsGot >= 3) completeTask("Cortinas fechadas. Ele não vê mais você pela janela.");
                break;
            case YARD_PAGES:
                taskProgress = yardPagesGot / 3.0;
                if (yardPagesGot >= 3) completeTask("Páginas do quintal recolhidas. A chuva não apagou a tinta.");
                break;
            case MIRROR: {
                boolean near = dist(px, pz, House.MIRROR_SPOT.x, House.MIRROR_SPOT.z) < 2.2f;
                boolean ok = near && (micMode
                        ? Logic.isWhisperBand(relDbNow, sensitivity)
                        : crouched);
                if (sustained.update(ok, dt)) {
                    completeTask("O espelho sussurrou de volta. Não olha de novo.");
                } else taskProgress = sustained.fraction();
                break;
            }
            default:
                break;
        }
    }

    private List<Integer> drawIndices(int total, int count) {
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < total; i++) all.add(i);
        Collections.shuffle(all, taskRnd);
        return all.subList(0, Math.min(count, total));
    }

    private void startNextTask() {
        if (tasksDone >= taskQueue.size()) return;
        currentTask = taskQueue.get(tasksDone);
        sounds.notifySound();
        switch (currentTask) {
            case SILENCE:
                sustained = new Logic.SustainedTask(8);
                taskText = "Tarefa nova: silêncio absoluto por 8 segundos";
                showMessage("Numero desconhecido",
                        "Mudei de ideia.\nFique em silêncio absoluto por 8 segundos.\nEstou ouvindo.", 6000);
                break;
            case WHISPER:
                sustained = new Logic.SustainedTask(2.5);
                taskText = "Tarefa nova: sussurre baixinho (sem gritar!)";
                showMessage("Numero desconhecido",
                        "Quero ouvir sua voz.\nSussurre baixinho, sem parar, por alguns segundos.\nAlto demais e eu vou aí.", 6500);
                break;
            case FUSE:
                fuseVisible = true;
                taskText = "Tarefa nova: ache o fusível (" + fuseSpot.room + ")";
                showMessage("Numero desconhecido",
                        "A porta não abre sem o fusível.\nEle está em: " + fuseSpot.room + ".\nRapido. E quieto.", 6000);
                break;
            case CANDLES:
                for (int i = 0; i < candleLit.length; i++) candleLit[i] = true;
                candlesOut = 0;
                taskText = "Tarefa nova: apague as 4 velas da casa";
                showMessage("Numero desconhecido",
                        "Apague as 4 velas.\nQuero a casa no escuro de verdade.", 6000);
                break;
            case PAGES:
                pagesGot = 0;
                for (int i = 0; i < pageActive.length; i++) { pageActive[i] = false; pageTaken[i] = false; }
                for (int i : drawIndices(House.PAGE_SPOTS.length, 3)) pageActive[i] = true;
                taskText = "Tarefa nova: ache as 3 páginas rasgadas";
                showMessage("Numero desconhecido",
                        "Rasgaram meu diário.\nAche as 3 páginas brilhando pela casa.\nNao leia.", 6500);
                break;
            case TV:
                tvOn = true;
                tvAttractTimer = 6;
                taskText = "Tarefa nova: desligue a TV da sala (o chiado atrai ele!)";
                showMessage("Numero desconhecido",
                        "A TV ligou sozinha na sala.\nDesligue antes que o chiado me chame.", 6000);
                break;
            case WINDOWS:
                windowsDone = 0;
                for (int i = 0; i < windowActive.length; i++) { windowActive[i] = false; windowClosed[i] = false; }
                for (int i : drawIndices(House.WINDOWS.length, 3)) windowActive[i] = true;
                taskText = "Tarefa nova: feche 3 janelas abertas";
                showMessage("Numero desconhecido",
                        "O vento está fazendo barulho nas janelas.\nFeche 3 delas. Devagar.", 6000);
                break;
            case TOY:
                hasToy = false; toyTaken = false; toyDropped = false;
                taskText = "Tarefa nova: pegue o ursinho no sofá da sala de estar";
                showMessage("Numero desconhecido",
                        "O ursinho está no sofá da sala de estar.\nMire nele e aperte USAR para pegar.\nDepois leve ao tapete redondo do quarto da criança.", 7500);
                break;
            case BREAKER:
                taskText = "Tarefa nova: religue o disjuntor na despensa";
                showMessage("Numero desconhecido",
                        "Quero ver você.\nReligue o disjuntor na despensa.\nSó por um instante.", 6000);
                break;
            case HIDE:
                sustained = new Logic.SustainedTask(6);
                taskText = "Tarefa nova: esconda-se até ele passar (6s escondido)";
                showMessage("Numero desconhecido",
                        "Estou indo te procurar.\nEsconda-se: guarda-roupa, cama, box ou caixa.\nSe eu não vir você entrar, não te acho.", 7500);
                break;
            case BATTERY:
                // Recoloca todas as baterias: a tarefa nunca fica impossivel
                // porque o jogador ja pegou as que viu.
                java.util.Arrays.fill(batteryTaken, false);
                battery = Math.min(battery, 28f);
                taskText = "Tarefa nova: pegue uma bateria pra lanterna (mire e USAR)";
                showMessage("Numero desconhecido",
                        "Sua lanterna está morrendo.\nTem baterias espalhadas pela casa e pelo quintal.\nMire numa e aperte USAR. No escuro, você e meu.", 7000);
                break;
            case PHOTOS:
                photosGot = 0;
                for (int i = 0; i < photoActive.length; i++) { photoActive[i] = false; photoTaken[i] = false; }
                for (int i : drawIndices(House.PHOTO_SPOTS.length, 3)) photoActive[i] = true;
                taskText = "Tarefa nova: recolha 3 fotos amaldiçoadas (luzinha nelas)";
                showMessage("Numero desconhecido",
                        "As fotos da parede estão olhando pra você.\nRecolha 3 fotos com a luzinha.\nNão encare os rostos riscados.", 7000);
                break;
            case ALTAR:
                altarGot = 0;
                java.util.Arrays.fill(altarLit, false);
                taskText = "Tarefa nova: acenda as 3 velas negras do altar da biblioteca";
                showMessage("Numero desconhecido",
                        "O altar da biblioteca apagou.\nAcenda as 3 velas negras.\nA chama azul não queima. Quase.", 7000);
                break;
            case GATE:
                gateDone = false;
                taskText = "Tarefa nova: tranque o portão do quintal (fundo do quintal)";
                showMessage("Numero desconhecido",
                        "O portão do quintal está batendo no vento.\nVá lá fora e tranque a corrente.\nDevagar: a corrente faz barulho.", 7500);
                break;
            case GENERATOR:
                generatorDone = false;
                taskText = "Tarefa nova: ligue o gerador no galpão do quintal";
                showMessage("Numero desconhecido",
                        "Quero ouvir o gerador roncar.\nEle fica no galpão do quintal.\nO barulho vai me chamar. Boa sorte.", 7500);
                break;
            case CURTAINS:
                curtainsGot = 0;
                for (int i = 0; i < curtainActive.length; i++) { curtainActive[i] = false; curtainClosed[i] = false; }
                for (int i : drawIndices(House.WINDOWS.length, 3)) curtainActive[i] = true;
                taskText = "Tarefa nova: feche 3 cortinas (luzinha nelas)";
                showMessage("Numero desconhecido",
                        "Estou vendo você pelas janelas.\nFeche 3 cortinas.\nTodas. Agora.", 6500);
                break;
            case DOLL_ALTAR:
                dollCarried = false; dollDelivered = false;
                taskText = "Tarefa nova: pegue a boneca e leve ao altar da biblioteca";
                showMessage("Numero desconhecido",
                        "A boneca saiu do lugar de novo.\nPegue ela (siga a luzinha) e deixe no altar da biblioteca.\nEla não gosta de ser carregada.", 8000);
                break;
            case SHED_KEY:
                hasShedKey = false; shedOpened = false;
                taskText = "Tarefa nova: ache a chave do galpão no quintal";
                showMessage("Numero desconhecido",
                        "Perdi a chave do galpão no quintal.\nAche ela e destranque a porta do galpão.\nNão pergunta o que tem lá dentro.", 7500);
                break;
            case MIRROR:
                sustained = new Logic.SustainedTask(2.5);
                taskText = micMode
                        ? "Tarefa nova: sussurre diante do espelho do banheiro"
                        : "Tarefa nova: agache diante do espelho do banheiro (segure)";
                showMessage("Numero desconhecido",
                        micMode ? "Vá ao espelho do banheiro.\nSussurre o meu nome. Baixinho.\nEle vai responder."
                                : "Vá ao espelho do banheiro.\nAgache diante dele e fique quieto.\nEle vai responder.", 7500);
                break;
            case YARD_PAGES:
                yardPagesGot = 0;
                for (int i = 0; i < yardPageActive.length; i++) { yardPageActive[i] = false; yardPageTaken[i] = false; }
                for (int i : drawIndices(House.YARD_PAGE_SPOTS.length, 3)) yardPageActive[i] = true;
                taskText = "Tarefa nova: ache 3 páginas no quintal (na chuva)";
                showMessage("Numero desconhecido",
                        "O vento espalhou páginas pelo quintal.\nRecolha 3 lá fora, na chuva.\nEu também gosto do quintal.", 7500);
                break;
            case DISTRACT:
                carryingCan = false; canThrown = false; canTakenIndex = -1;
                taskText = "Tarefa nova: pegue uma lata e jogue pra distrair ele";
                showMessage("Numero desconhecido",
                        "Quero ouvir um barulho longe de você.\nPegue uma lata (luzinha), mire pra longe e aperte USAR pra jogar.\nEle vai atrás do som.", 8000);
                break;
        }
        claimSent = false;
        if (playMode == PlayMode.MP_HOST && net != null && currentTask != null) {
            net.send("TASKSTART", currentTask.ordinal() + "|"
                    + activeCsv(pageActive) + "|" + activeCsv(windowActive) + "|"
                    + activeCsv(photoActive) + "|" + activeCsv(curtainActive) + "|"
                    + activeCsv(yardPageActive) + "|" + taskText);
        }
    }

    private static String activeCsv(boolean[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (arr[i]) { if (sb.length() > 0) sb.append(','); sb.append(i); }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }
    private static void applyCsv(boolean[] arr, String csv) {
        java.util.Arrays.fill(arr, false);
        if (csv == null || csv.equals("-") || csv.isEmpty()) return;
        for (String part : csv.split(",")) {
            try {
                int i = Integer.parseInt(part.trim());
                if (i >= 0 && i < arr.length) arr[i] = true;
            } catch (NumberFormatException ignored) {}
        }
    }

    private void completeTask(String praise) {
        if (playMode == PlayMode.MP_CLIENT) {
            // Host confirma: reivindica uma vez por tarefa.
            if (!claimSent && currentTask != null && net != null) {
                claimSent = true;
                net.send("CLAIM", String.valueOf(currentTask.ordinal()));
            }
            return;
        }
        boolean wasTask = currentTask != null;
        currentTask = null;
        sustained = null;
        tasksDone++;
        sounds.confirm();
        if (tasksDone >= tasksTotal) {
            taskText = hasKey ? "Agora saia pela porta da frente!"
                    : "Tarefas prontas. Falta a chave!";
            showMessage("Numero desconhecido",
                    praise + "\n" + (hasKey ? "Pode sair. Se conseguir." : "Agora a chave."), 5500);
        } else {
            taskText = hasKey ? "Você tem a chave. Faltam tarefas..."
                    : "Ache a chave e escape pela porta da frente";
            nextTaskAt = timeSec + 8;
            showMessage("Numero desconhecido", praise, 4500);
        }
        if (wasTask && playMode == PlayMode.MP_HOST && net != null) {
            net.send("TASKDONE", tasksDone + "|" + praise);
        }
        claimSent = false;
    }

    /** Cliente aplicando a conclusão confirmada pelo host. */
    private void completeTaskRemote(int doneCount, String praise) {
        currentTask = null;
        sustained = null;
        tasksDone = doneCount;
        claimSent = false;
        sounds.confirm();
        taskText = tasksDone >= tasksTotal
                ? (hasKey ? "Agora saia pela porta da frente!"
                          : "Tarefas prontas. Falta a chave!")
                : "Ache a chave e escape pela porta da frente";
        showMessage("Numero desconhecido", praise, 4500);
    }

    // ---- monstro ----
    private void setMonsterTarget(float tx, float tz) {
        monsterTargetX = tx; monsterTargetZ = tz;
        ArrayDeque<float[]> monsterPath = new ArrayDeque<>();
        int from = House.nearestNode(mx, mz);
        int to = House.nearestNode(tx, tz);
        List<Integer> nodes = House.path(from, to);
        float dNode = dist(mx, mz, House.NODES[from][0], House.NODES[from][1]);
        boolean targetShed = tx > 8.1f && tz > 12.7f && tz < 17.7f;
        boolean monsterShed = mx > 8.1f && mz > 12.7f && mz < 17.7f;
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) {
                // Passa pela porta entre os comodos: nao trava em movel/parede.
                monsterPath.add(House.doorBetween(nodes.get(i - 1), nodes.get(i)));
            }
            if (i == 0 && dNode < 0.6f) continue;
            // No do galpao nao vira waypoint quando a rota entra/sai dele:
            // quem manda e a abertura oeste (waypoints abaixo).
            if (nodes.get(i) == 15 && targetShed != monsterShed) continue;
            monsterPath.add(new float[]{House.NODES[nodes.get(i)][0], House.NODES[nodes.get(i)][1]});
        }
        // Galpao do quintal: entra/sai pela abertura oeste, nao pela parede.
        if (monsterShed && !targetShed) {
            monsterPath.addFirst(new float[]{6.9f, 11.6f});
            monsterPath.addFirst(new float[]{6.9f, 15.2f}); // sai primeiro
        } else if (targetShed && !monsterShed) {
            monsterPath.add(new float[]{6.9f, 11.6f}); // contorna o norte
            monsterPath.add(new float[]{6.9f, 15.2f}); // entra por ultimo
        }
        monsterPath.add(new float[]{tx, tz});
        monsterNav.setRoute(new ArrayList<>(monsterPath), tx, tz, mx, mz);
    }

    /**
     * Um passo do monstro (solo e bot do treino) com a navegação da
     * 0.6.2: sem rebuild de rota por frame, contorno em grade, desvio
     * lateral e, no canto, agarrar ou desistir — nunca bugado.
     * canGrab só quando ele sabe onde o jogador está, o jogador está
     * parado e não está escondido seguro.
     */
    private void stepMonster(double dt, float speed, boolean canGrab) {
        Logic.NavResult r = monsterNav.step(dt, mx, mz, speed,
                House.COLLISION, House.MIN_X, House.MAX_X,
                House.MIN_Z, House.YARD_MAX_Z, canGrab);
        mx = r.x; mz = r.z;
        monsterMoving = r.moving;
        if (r.moving && (r.dirX != 0 || r.dirZ != 0)) {
            mYaw = (float) Math.atan2(-r.dirX, -r.dirZ);
        }
        monsterAnimPhase += dt * Logic.monsterAnimRate(
                monsterMode == MonsterMode.CHASE, r.actualSpeed);
        if (r.event == Logic.NavEvent.GRAB) {
            boolean safeHidden = hidden && Logic.hiddenIsSafe(monsterSawEnter);
            if (!safeHidden && !spectator) caught();
        } else if (r.event == Logic.NavEvent.ABANDONED) {
            // Desistiu de verdade: volta a investigar/patrulhar e dá
            // um respiro antes de perseguir de novo pelo mesmo canto.
            monsterMode = MonsterMode.INVESTIGATE;
            investigateWait = 2.6;
            monsterGiveUpTime = 2.5;
            loseTimer = 0;
        }
    }

    /** Tempo que o jogador está parado (em pé ou agachado, tanto faz). */
    private void trackPlayerStill(double dt) {
        if (Float.isNaN(lastPlayerX)
                || Math.hypot(px - lastPlayerX, pz - lastPlayerZ) > 0.03) {
            playerStillTime = 0;
        } else {
            playerStillTime += dt;
        }
        lastPlayerX = px; lastPlayerZ = pz;
        monsterGiveUpTime = Math.max(0, monsterGiveUpTime - dt);
    }

    private static float dist(float x1, float z1, float x2, float z2) {
        float dx = x2 - x1, dz = z2 - z1;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Ele está vendo o jogador AGORA? (0.6.3) Cone de visão real na
     * direção que ele encara, alcance por postura/lanterna/dificuldade
     * e parede bloqueando. Antes era omnidirecional até 7,5 m: ele
     * perseguia jogador silencioso pelas costas — telepatia.
     */
    private boolean monsterSeesPlayer(float dPlayer) {
        boolean safeHidden = hidden && Logic.hiddenIsSafe(monsterSawEnter);
        boolean wallClear = !Logic.segmentBlocked(mx, mz, px, pz,
                House.LOS_BLOCKERS);
        double detect = Logic.detectionRange(runHeld && !crouched, crouched,
                flashlightOn && !hidden, difficulty);
        double facing = Logic.monsterFacingDot(mx, mz, mYaw, px, pz);
        return Logic.monsterCanSee(dPlayer, facing, detect, wallClear,
                safeHidden, flashlightOn && !hidden);
    }

    private void updateMonster(double dt) {
        if (isMultiplayer()) {
            // Monstro é outro jogador: posição vem da rede.
            if (localMonster) {
                mx = px; mz = pz; mYaw = yaw;
                monsterMoving = Math.abs(joyX) > 0.12 || Math.abs(joyY) > 0.12;
                if (monsterMoving) monsterAnimPhase += dt * (runHeld ? 9.5 : 6.5);
            } else {
                for (RemotePlayer rp : remotes.values()) {
                    if (rp.monster) {
                        float ox = mx, oz = mz;
                        mx += (rp.x - mx) * Math.min(1f, (float) dt * 12f);
                        mz += (rp.z - mz) * Math.min(1f, (float) dt * 12f);
                        mYaw = rp.yaw;
                        monsterMoving = dist(ox, oz, mx, mz) > dt * 0.4;
                        if (monsterMoving) monsterAnimPhase += dt * 8;
                        monsterMode = rp.noiseDb > 0 ? MonsterMode.CHASE
                                : MonsterMode.PATROL;
                    }
                }
            }
            return;
        }
        if (playMode == PlayMode.TRAIN_MONSTER) {
            mx = px; mz = pz; mYaw = yaw;
            monsterMoving = Math.abs(joyX) > 0.12 || Math.abs(joyY) > 0.12;
            if (monsterMoving) monsterAnimPhase += dt * (runHeld ? 9.5 : 6.5);
            updateBotSurvivor(dt);
            return;
        }
        if (playMode == PlayMode.TRAIN_SURVIVOR) {
            updateBotMonster(dt);
            return;
        }
        trackPlayerStill(dt);
        float dPlayer = dist(mx, mz, px, pz);
        boolean sees = monsterSeesPlayer(dPlayer);
        double detect = Logic.detectionRange(runHeld && !crouched, crouched,
                flashlightOn && !hidden, difficulty);
        // 0.6.3: desconfiança visual. Ver de raspão na borda do cone
        // não vira perseguição instantânea; de perto/lanterna/correndo
        // confirma rápido. Sem ver, a desconfiança esfria.
        boolean giveUpPause = monsterGiveUpTime > 0 && dPlayer > 1.6f;
        if (sees && !hidden && !giveUpPause) {
            sightSuspicion += dt * Logic.sightSuspicionRate(dPlayer, detect,
                    flashlightOn, runHeld && !crouched, crouched);
            if (sightSuspicion >= 1.0) {
                lastKnownX = px; lastKnownZ = pz; hasLastKnown = true;
                if (monsterMode != MonsterMode.CHASE) {
                    monsterMode = MonsterMode.CHASE;
                    sounds.chaseSting();
                    showMessage("Ele viu você!", flashlightOn
                            ? "A lanterna entregou você!" : "", 1900);
                    setMonsterTarget(px, pz);
                } else if (dist(monsterTargetX, monsterTargetZ, px, pz) > 0.85f
                        || (monsterNav.isEmpty()
                            && monsterNav.cooldownLeft() <= 0)) {
                    setMonsterTarget(px, pz);
                }
                loseTimer = 0;
            } else if (sightSuspicion > 0.45
                    && monsterMode == MonsterMode.PATROL) {
                // Viu algo: investiga o ponto, sem saber que é você.
                monsterMode = MonsterMode.INVESTIGATE;
                lastKnownX = px; lastKnownZ = pz; hasLastKnown = true;
                setMonsterTarget(px, pz);
                investigateWait = 0;
            }
        } else {
            sightSuspicion = Math.max(0, sightSuspicion - dt * 0.55);
        }
        if (hidden && monsterSawEnter) {
            // Viu entrar: vai direto ao esconderijo arrancar o jogador.
            if (monsterMode != MonsterMode.CHASE) monsterMode = MonsterMode.CHASE;
            lastKnownX = px; lastKnownZ = pz; hasLastKnown = true;
            if (dist(monsterTargetX, monsterTargetZ, px, pz) > 0.5f) {
                setMonsterTarget(px, pz);
            }
            loseTimer = 0;
        }

        float speed;
        switch (monsterMode) {
            case CHASE:
                speed = Logic.monsterChaseSpeed(difficulty);
                loseTimer += dt;
                // Só renova o rastro vendo de verdade, ouvindo barulho
                // alto novo (heardLoud) ou sabendo do esconderijo.
                // Silêncio + sair da vista = ele vai ao último ponto
                // conhecido, procura e desiste (0.6.3).
                if ((sees && sightSuspicion >= 1.0)
                        || (hidden && monsterSawEnter)) {
                    loseTimer = 0;
                } else if (loseTimer > Logic.monsterLoseTrailSeconds(difficulty)) {
                    monsterMode = MonsterMode.INVESTIGATE;
                    investigateWait = 0;
                    sightSuspicion = 0;
                    if (hasLastKnown) setMonsterTarget(lastKnownX, lastKnownZ);
                }
                break;
            case INVESTIGATE:
                speed = Logic.monsterInvestigateSpeed(difficulty);
                if (monsterNav.isEmpty()) {
                    investigateWait += dt;
                    // Procura olhando pros lados no ponto ouvido/visto.
                    if (!monsterMoving) {
                        mYaw += (float) (Math.sin(timeSec * 1.7) * dt * 1.6);
                    }
                    if (investigateWait > 2.5) {
                        monsterMode = MonsterMode.PATROL;
                        hasLastKnown = false;
                        sightSuspicion = 0;
                    }
                }
                break;
            default:
                speed = Logic.monsterPatrolSpeed(difficulty);
                if (monsterNav.isEmpty()) {
                    // Patrulha sorteia cômodo sem olhar pro jogador:
                    // nunca mira nele, só evita repetir o mesmo nó.
                    int node;
                    do {
                        node = rnd.nextInt(House.NODES.length);
                    } while (node == patrolNode);
                    patrolNode = node;
                    setMonsterTarget(House.NODES[node][0], House.NODES[node][1]);
                }
        }

        boolean safeHidden = hidden && Logic.hiddenIsSafe(monsterSawEnter);
        boolean wallClear = !Logic.segmentBlocked(mx, mz, px, pz,
                House.LOS_BLOCKERS);
        boolean canGrab = monsterMode == MonsterMode.CHASE && !safeHidden
                && playerStillTime > 0.7
                && ((sees && sightSuspicion >= 1.0)
                    || (hidden && monsterSawEnter)
                    || (wallClear && dPlayer < Logic.MONSTER_GRAB_RADIUS));
        stepMonster(dt, speed, canGrab);
    }

    private void updateAudio(double dt) {
        if (localMonster) {
            sounds.setHeartbeat(0, false);
            sounds.setBreathing(0);
            sounds.setTvStatic(0);
            return;
        }
        float d = dist(mx, mz, px, pz);
        boolean chase = monsterMode == MonsterMode.CHASE;
        float heart = chase ? 0.75f : d < 3.5f ? 0.55f : d < 6.5f ? 0.28f : 0f;
        sounds.setHeartbeat(heart, chase || d < 3.5f);
        float breathVol = chase ? 0.5f : runTime > 1.5 ? 0.38f : d < 3f ? 0.3f : 0f;
        sounds.setBreathing(breathVol);
        if (monsterMoving && d < 14f) {
            monsterStepTimer -= dt;
            if (monsterStepTimer <= 0) {
                monsterStepTimer = chase ? 0.38 : monsterMode == MonsterMode.INVESTIGATE ? 0.5 : 0.62;
                sounds.monsterStep(Math.min(0.6f, 1.5f / Math.max(1.5f, d)));
            }
        }
        if (tvOn) {
            float tvD = dist(px, pz, House.TV_SPOT.x, House.TV_SPOT.z);
            sounds.setTvStatic(Math.min(0.5f, 2.2f / Math.max(2f, tvD)));
        } else {
            sounds.setTvStatic(0);
        }
        ambientEventTimer -= dt;
        if (ambientEventTimer <= 0) {
            ambientEventTimer = 13 + rnd.nextDouble() * 13;
            if (monsterMode == MonsterMode.PATROL && d > 5f) {
                int pick = rnd.nextInt(3);
                if (pick == 0) sounds.creak();
                else if (pick == 1) sounds.growlFar();
                else if (difficulty == Logic.Difficulty.MEDIO
                        || difficulty == Logic.Difficulty.DIFICIL) {
                    spawnGhostFigure();
                } else sounds.creak();
            }
        }
    }


    /**
     * Casa muito mais assombrada (0.6.0, só Pesadelo, só Sobrevivência):
     * espíritos atravessando, monstro falso, jumpscare do nada (justo:
     * susto sem matar, som com janela de ignorar do microfone),
     * sussurro chamando você, paredes respirando, passos atrás e
     * bilhete que muda de texto. Um evento a cada 14-26s, jumpscare
     * no máximo a cada ~70s e nunca com ele de verdade por perto.
     */
    private void updateHaunting(double dt) {
        if (stepsBehindLeft > 0) {
            stepsBehindTimer -= dt;
            if (stepsBehindTimer <= 0) {
                stepsBehindTimer = 0.42;
                stepsBehindLeft--;
                sounds.monsterStep(0.5f);
            }
        }
        if (playMode != PlayMode.SINGLE
                || !Logic.hauntingEnabled(difficulty) || localMonster) return;
        // Espírito atravessa o corredor e some.
        if (timeSec < spiritUntil) {
            spiritX += spiritVx * (float) dt;
            spiritZ += spiritVz * (float) dt;
        }
        hauntTimer -= dt;
        if (hauntTimer > 0) return;
        hauntTimer = Logic.HAUNT_INTERVAL_MIN + rnd.nextDouble()
                * (Logic.HAUNT_INTERVAL_MAX - Logic.HAUNT_INTERVAL_MIN);
        Logic.HauntEvent ev = Logic.pickHauntEvent(rnd, lastHaunt,
                timeSec - lastJumpscareAt);
        if (ev == Logic.HauntEvent.JUMPSCARE && monsterDist < 4.5f) {
            ev = Logic.HauntEvent.WHISPER_NAME; // justo: não mascara o real
        }
        lastHaunt = ev;
        float fx = (float) -Math.sin(yaw), fz = (float) -Math.cos(yaw);
        float rx = (float) Math.cos(yaw), rz = (float) -Math.sin(yaw);
        switch (ev) {
            case SPIRIT_CROSSING: {
                float side = rnd.nextBoolean() ? 1f : -1f;
                spiritX = px + fx * 6.5f + rx * 3.2f * side;
                spiritZ = pz + fz * 6.5f + rz * 3.2f * side;
                spiritVx = -rx * 2.6f * side;
                spiritVz = -rz * 2.6f * side;
                spiritYaw = (float) Math.atan2(-spiritVx, -spiritVz);
                spiritUntil = timeSec + 2.4;
                sounds.whisperReverse();
                break;
            }
            case FAKE_MONSTER: {
                fakeMonsterX = px + fx * 7f;
                fakeMonsterZ = pz + fz * 7f;
                fakeMonsterYaw = yaw + (float) Math.PI;
                fakeMonsterUntil = timeSec + 1.3;
                sounds.whisper();
                break;
            }
            case JUMPSCARE: {
                lastJumpscareAt = timeSec;
                fakeMonsterX = px + fx * 1.15f;
                fakeMonsterZ = pz + fz * 1.15f;
                fakeMonsterYaw = yaw + (float) Math.PI;
                fakeMonsterUntil = timeSec + 0.5;
                scareFlash = 0.75f;
                sounds.scare(); // janela de ignorar: não entrega pelo mic
                sounds.growl();
                break;
            }
            case WHISPER_NAME:
                sounds.whisperReverse();
                showMessage("...você...",
                        "Um sussurro chamou você pelo corredor.\nNão era ele. Ou era?",
                        3200);
                break;
            case WALLS_BREATHING:
                hallucinationUntil = timeSec + 2.6;
                sounds.creak();
                break;
            case STEPS_BEHIND:
                stepsBehindLeft = 3;
                stepsBehindTimer = 0;
                break;
            case NOTE_CHANGES:
                sounds.note();
                showMessage("Bilhete",
                        "Não olhe atrás.\nnão olhe atrás não olhe atrás\nNÃO OLHE ATRÁS",
                        3800);
                break;
        }
    }

    /** Espírito translúcido (pálido, emissivo fraco): atravessa e some. */
    private void addSpirit(Dyn dyn, double t, float x, float z, float faceYaw) {
        float fade = (float) Math.min(1.0,
                Math.max(0.15, (spiritUntil - timeSec) / 2.4));
        float em = 0.30f * fade;
        float bobS = (float) Math.sin(t * 2.1) * 0.05f;
        addRotBox(dyn, x, 0.75f + bobS, z, 0.52f, 1.5f, 0.34f,
                faceYaw, 0.06f, 0.62f, 0.70f, 0.85f, em);
        addRotBox(dyn, x, 1.72f + bobS, z, 0.30f, 0.42f, 0.28f,
                faceYaw, 0.18f, 0.78f, 0.84f, 0.95f, em);
        float fx = (float) -Math.sin(faceYaw), fz = (float) -Math.cos(faceYaw);
        float rx = (float) Math.cos(faceYaw), rz = (float) -Math.sin(faceYaw);
        for (int side = -1; side <= 1; side += 2) {
            addBox(dyn, new House.RBox(
                    x + fx * 0.16f + rx * 0.08f * side, 1.78f + bobS,
                    z + fz * 0.16f + rz * 0.08f * side,
                    0.045f, 0.045f, 0.045f, 0.85f, 0.92f, 1f, 0.9f * fade));
            addRotBox(dyn, x + rx * 0.34f * side, 1.05f + bobS,
                    z + rz * 0.34f * side, 0.11f, 0.95f, 0.11f,
                    faceYaw, 0.22f * side, 0.60f, 0.68f, 0.84f, em);
        }
    }

    /** Figura parada no fim do corredor que some ao olhar: só susto. */
    private void spawnGhostFigure() {
        float fx = (float) -Math.sin(yaw), fz = (float) -Math.cos(yaw);
        float gx = px + fx * 7.5f, gz = pz + fz * 7.5f;
        if (gx < House.MIN_X + 0.6f || gx > House.MAX_X - 0.6f
                || gz < House.MIN_Z + 0.6f || gz > House.YARD_MAX_Z - 0.6f) return;
        if (Logic.segmentBlocked(px, pz, gx, gz, House.LOS_BLOCKERS)) return;
        ghostX = gx; ghostZ = gz;
        ghostYaw = yaw + (float) Math.PI;
        ghostUntil = timeSec + 1.6;
        sounds.whisper();
    }

    // ---- interação (alcance generoso, prioridade por tarefa) ----
    private enum Action {
        NONE, KEY, FUSE, BATTERY, CANDLE, PAGE, TV, WINDOW, BREAKER,
        TOY_PICKUP, TOY_DROP, HIDE_ENTER, HIDE_EXIT, NOTE, EXIT,
        PHOTO, ALTAR_CANDLE, GATE, GENERATOR, CURTAIN, DOLL_PICKUP,
        DOLL_DROP, SHED_KEY_PICKUP, SHED_DOOR, YARD_PAGE, CAN_PICKUP, CAN_THROW
    }
    private static final class Cand {
        String label; float x, y, z, score; Action action; int index;
        boolean big, wallMounted;
    }

    /**
     * Interação pela MIRA central (0.4.0): o alvo precisa estar no centro
     * da câmera (cone generoso), com fallback encostado para alvo grande.
     * Quem está mais no centro ganha — bilhete/esconderijo perto não
     * rouba mais o USAR do item mirado (causa provável do urso "impossível").
     */
    private Cand bestInteract() {
        if (hidden) {
            crosshairHot = true;
            Cand c = new Cand();
            c.label = "Sair do esconderijo";
            c.action = Action.HIDE_EXIT;
            return c;
        }
        List<Cand> cands = new ArrayList<>();
        float eyeY = crouched ? 1.02f : 1.62f;
        float sinY = (float) Math.sin(yaw), cosY = (float) Math.cos(yaw);
        float sinP = (float) Math.sin(pitch), cosP = (float) Math.cos(pitch);
        float fx = -sinY * cosP, fy = sinP, fz = -cosY * cosP;
        java.util.function.BiConsumer<Cand, Float> add = (c, prio) -> {
            float dx = c.x - px, dy = c.y - eyeY, dz = c.z - pz;
            float d3 = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float d = dist(px, pz, c.x, c.z);
            float aimDot = d3 < 0.01f ? 1f : (dx * fx + dy * fy + dz * fz) / d3;
            if (!Logic.aimEligible(d, aimDot, c.big)) return;
            // Nao interage atraves de parede (bilhete/janela na parede: ok).
            if (!c.wallMounted && d > 1.05f
                    && Logic.segmentBlocked(px, pz, c.x, c.z, House.LOS_BLOCKERS)) return;
            c.score = Logic.aimScore(d, aimDot, prio);
            cands.add(c);
        };
        if (!hasKey) add.accept(cand("Pegar a chave", keySpot.x, keySpot.y, keySpot.z, Action.KEY, 0), 3f);
        if (currentTask == Logic.TaskType.FUSE && fuseVisible && !fuseTaken) {
            add.accept(cand("Pegar o fusível", fuseSpot.x, fuseSpot.y, fuseSpot.z, Action.FUSE, 0), 3f);
        }
        // Baterias espalhadas: sempre pegaveis, recarregam a lanterna.
        for (int i = 0; i < House.BATTERY_SPOTS.length; i++) {
            if (!batteryTaken[i]) {
                add.accept(cand("Pegar a bateria", House.BATTERY_SPOTS[i].x, House.BATTERY_SPOTS[i].y,
                        House.BATTERY_SPOTS[i].z, Action.BATTERY, i),
                        currentTask == Logic.TaskType.BATTERY ? 3f : 1.6f);
            }
        }
        if (currentTask == Logic.TaskType.CANDLES) {
            for (int i = 0; i < candleLit.length; i++) {
                if (candleLit[i]) {
                    add.accept(cand("Apagar a vela", House.CANDLES[i][0], 1.05f,
                            House.CANDLES[i][1], Action.CANDLE, i), 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.PAGES) {
            for (int i = 0; i < pageActive.length; i++) {
                if (pageActive[i] && !pageTaken[i]) {
                    add.accept(cand("Pegar a página", House.PAGE_SPOTS[i].x, 0.9f,
                            House.PAGE_SPOTS[i].z, Action.PAGE, i), 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.TV && tvOn) {
            Cand c = cand("Desligar a TV", House.TV_SPOT.x, 1.0f, House.TV_SPOT.z, Action.TV, 0);
            c.big = true;
            add.accept(c, 3f);
        }
        if (currentTask == Logic.TaskType.WINDOWS) {
            for (int i = 0; i < windowActive.length; i++) {
                if (windowActive[i] && !windowClosed[i]) {
                    Cand c = cand("Fechar a janela", House.WINDOWS[i][0], 1.8f,
                            House.WINDOWS[i][1], Action.WINDOW, i);
                    c.big = true; c.wallMounted = true;
                    add.accept(c, 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.BREAKER) {
            Cand c = cand("Religar o disjuntor", House.BREAKER_SPOT.x, 1.5f,
                    House.BREAKER_SPOT.z, Action.BREAKER, 0);
            c.wallMounted = true;
            add.accept(c, 3f);
        }
        if (currentTask == Logic.TaskType.TOY) {
            if (!hasToy && !toyDropped) {
                add.accept(cand("Pegar o ursinho", House.TOY_PICKUP.x, 0.85f,
                        House.TOY_PICKUP.z, Action.TOY_PICKUP, 0), 3.4f);
            } else if (hasToy) {
                Cand c = cand("Deixar o ursinho no tapete", House.TOY_DROP.x, 0.35f,
                        House.TOY_DROP.z, Action.TOY_DROP, 0);
                c.big = true;
                add.accept(c, 3.4f);
            }
        }
        if (currentTask == Logic.TaskType.PHOTOS) {
            for (int i = 0; i < photoActive.length; i++) {
                if (photoActive[i] && !photoTaken[i]) {
                    Cand c = cand("Pegar a foto", House.PHOTO_SPOTS[i].x, 1.7f,
                            House.PHOTO_SPOTS[i].z, Action.PHOTO, i);
                    c.wallMounted = true;
                    add.accept(c, 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.ALTAR) {
            for (int i = 0; i < altarLit.length; i++) {
                if (!altarLit[i]) {
                    add.accept(cand("Acender a vela negra", House.ALTAR_CANDLES[i][0],
                            0.45f, House.ALTAR_CANDLES[i][1], Action.ALTAR_CANDLE, i), 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.GATE && !gateDone) {
            Cand c = cand("Trancar o portão", House.GATE_SPOT.x, 1.1f,
                    House.GATE_SPOT.z, Action.GATE, 0);
            c.big = true; c.wallMounted = true;
            add.accept(c, 3f);
        }
        if (currentTask == Logic.TaskType.GENERATOR && !generatorDone) {
            Cand c = cand("Ligar o gerador", House.GENERATOR_SPOT.x, 0.8f,
                    House.GENERATOR_SPOT.z, Action.GENERATOR, 0);
            c.big = true;
            add.accept(c, 3f);
        }
        if (currentTask == Logic.TaskType.CURTAINS) {
            for (int i = 0; i < curtainActive.length; i++) {
                if (curtainActive[i] && !curtainClosed[i]) {
                    Cand c = cand("Fechar a cortina", House.WINDOWS[i][0], 1.8f,
                            House.WINDOWS[i][1], Action.CURTAIN, i);
                    c.big = true; c.wallMounted = true;
                    add.accept(c, 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.DOLL_ALTAR && !dollDelivered) {
            if (!dollCarried) {
                float[] d = House.DOLL_SPOTS[dollSpot % House.DOLL_SPOTS.length];
                add.accept(cand("Pegar a boneca", d[0], 0.7f, d[1],
                        Action.DOLL_PICKUP, 0), 3.4f);
            } else {
                Cand c = cand("Deixar a boneca no altar", House.ALTAR_SPOT.x, 0.5f,
                        House.ALTAR_SPOT.z, Action.DOLL_DROP, 0);
                c.big = true;
                add.accept(c, 3.4f);
            }
        }
        if (currentTask == Logic.TaskType.SHED_KEY && !shedOpened) {
            if (!hasShedKey) {
                add.accept(cand("Pegar a chave do galpão", House.SHED_KEY_SPOT.x,
                        House.SHED_KEY_SPOT.y, House.SHED_KEY_SPOT.z, Action.SHED_KEY_PICKUP, 0), 3f);
            } else {
                Cand c = cand("Destrancar o galpão", House.SHED_DOOR_SPOT.x, 1.1f,
                        House.SHED_DOOR_SPOT.z, Action.SHED_DOOR, 0);
                c.big = true; c.wallMounted = true;
                add.accept(c, 3f);
            }
        }
        if (currentTask == Logic.TaskType.YARD_PAGES) {
            for (int i = 0; i < yardPageActive.length; i++) {
                if (yardPageActive[i] && !yardPageTaken[i]) {
                    add.accept(cand("Pegar a página", House.YARD_PAGE_SPOTS[i].x,
                            House.YARD_PAGE_SPOTS[i].y, House.YARD_PAGE_SPOTS[i].z, Action.YARD_PAGE, i), 3f);
                }
            }
        }
        if (currentTask == Logic.TaskType.DISTRACT && !canThrown) {
            if (!carryingCan) {
                for (int i = 0; i < House.CAN_SPOTS.length; i++) {
                    if (i == canTakenIndex) continue;
                    add.accept(cand("Pegar a lata", House.CAN_SPOTS[i].x, House.CAN_SPOTS[i].y,
                            House.CAN_SPOTS[i].z, Action.CAN_PICKUP, i), 3f);
                }
            }
        }
        for (int i = 0; i < House.HIDE_SPOTS.length; i++) {
            House.HideSpot h = House.HIDE_SPOTS[i];
            Cand c = cand("Esconder: " + h.name, h.exitX, 1.1f, h.exitZ,
                    Action.HIDE_ENTER, i);
            c.big = true;
            add.accept(c, 1.2f);
        }
        for (int i = 0; i < House.NOTES.length; i++) {
            Cand c = cand("Ler o bilhete", House.NOTES[i][0], 1.4f, House.NOTES[i][1],
                    Action.NOTE, i);
            c.wallMounted = true;
            add.accept(c, 0f);
        }
        Cand exit = cand("Abrir a porta", House.EXIT_X, 1.2f, House.EXIT_Z, Action.EXIT, 0);
        exit.big = true; exit.wallMounted = true;
        add.accept(exit, 2.5f);
        Cand best = null;
        for (Cand c : cands) if (best == null || c.score > best.score) best = c;
        if (best == null && carryingCan) {
            // Carregando a lata e sem alvo na mira: USAR joga a lata.
            Cand c = cand("Jogar a lata (barulho longe)", px, 1.4f, pz,
                    Action.CAN_THROW, 0);
            crosshairHot = true;
            return c;
        }
        crosshairHot = best != null;
        return best;
    }

    private Cand cand(String label, float x, float y, float z, Action a, int idx) {
        Cand c = new Cand();
        c.label = label; c.x = x; c.y = y; c.z = z; c.action = a; c.index = idx;
        return c;
    }

    private void updateInteractLabel() {
        Cand c = bestInteract();
        interactLabel = c == null ? "" : c.label;
    }

    private void doInteract() {
        Cand c = bestInteract();
        if (c == null) return;
        if (!micMode) simNoise = Math.max(simNoise, (float) Logic.simInteractNoise(crouched));
        switch (c.action) {
            case KEY:
                hasKey = true;
                sounds.keyPickup();
                showMessage("Você pegou a chave",
                        tasksDone >= tasksTotal ? "Agora corra pra porta da frente!"
                                : "Mas ele ainda quer brincar. Faltam tarefas.", 4500);
                if (tasksDone >= tasksTotal) taskText = "Agora saia pela porta da frente!";
                break;
            case FUSE:
                fuseTaken = true; fuseVisible = false;
                sounds.fusePickup();
                break;
            case BATTERY:
                batteryTaken[c.index] = true;
                batteriesGot++;
                battery = Logic.batteryAfterPickup(battery);
                flashlightOn = true;
                sounds.batteryPickup();
                if (currentTask == Logic.TaskType.BATTERY) {
                    completeTask("Bateria nova. A lanterna voltou. Cuidado: ela te entrega de perto.");
                } else {
                    showMessage("Bateria pega",
                            "Lanterna recarregada. Baterias pegas: " + batteriesGot + ".", 2600);
                }
                break;
            case CANDLE:
                candleLit[c.index] = false;
                candlesOut++;
                sounds.candle();
                showMessage("Vela apagada", candlesOut + " de 4.", 2200);
                break;
            case PAGE:
                pageTaken[c.index] = true;
                pagesGot++;
                sounds.page();
                showMessage("Página " + pagesGot + " de 3",
                        "“...ele ouve até o pensamento...”", 3200);
                break;
            case TV:
                tvOn = false;
                sounds.setTvStatic(0);
                sounds.flashlightClick();
                completeTask("TV desligada. Silêncio de novo.");
                break;
            case WINDOW:
                windowClosed[c.index] = true;
                windowsDone++;
                sounds.windowClose();
                showMessage("Janela fechada", windowsDone + " de 3.", 2200);
                break;
            case BREAKER:
                sounds.breaker();
                lightsBoostUntil = timeSec + 4.5;
                completeTask("As luzes acenderam! ...e já estão falhando.");
                break;
            case TOY_PICKUP:
                hasToy = true; toyTaken = true; carryingToy = true;
                toyCarrierId = myId;
                sounds.toyPickup();
                taskText = "Carregando o ursinho: leve ao tapete redondo do parquinho";
                showMessage("Ursinho pego",
                        "Agora leve ao tapete redondo do quarto da criança.\nSiga a luzinha no tapete, mire e aperte USAR.", 5500);
                break;
            case TOY_DROP:
                hasToy = false; toyDropped = true; carryingToy = false;
                toyCarrierId = -1;
                sounds.toyPickup();
                completeTask("Ursinho no lugar. Ele parou de chorar.");
                break;
            case PHOTO:
                photoTaken[c.index] = true; photosGot++;
                sounds.page();
                showMessage("Foto " + photosGot + " de 3",
                        "O rosto da foto está riscado. E molhado.", 3000);
                break;
            case ALTAR_CANDLE:
                altarLit[c.index] = true; altarGot++;
                sounds.candle();
                showMessage("Vela negra acesa", altarGot + " de 3. Chama azul...", 2600);
                break;
            case GATE:
                gateDone = true;
                sounds.locked(); sounds.creak();
                completeTask("Portão trancado. A corrente fez barulho... ele ouviu?");
                break;
            case GENERATOR:
                generatorDone = true;
                sounds.breaker(); sounds.growlFar();
                lightsBoostUntil = timeSec + 6;
                if (monsterMode == MonsterMode.PATROL) {
                    monsterMode = MonsterMode.INVESTIGATE;
                    setMonsterTarget(House.GENERATOR_SPOT.x, House.GENERATOR_SPOT.z);
                }
                completeTask("Gerador ligado! O ronco chamou ele. Saia do galpão!");
                break;
            case CURTAIN:
                curtainClosed[c.index] = true; curtainsGot++;
                sounds.windowClose();
                showMessage("Cortina fechada", curtainsGot + " de 3.", 2200);
                break;
            case DOLL_PICKUP:
                dollCarried = true; dollCarrierId = myId;
                sounds.toyPickup(); sounds.whisper();
                taskText = "Carregando a boneca: leve ao altar da biblioteca";
                showMessage("Boneca pega",
                        "Ela está fria demais.\nLeve ao altar da biblioteca, siga a luzinha.", 5000);
                break;
            case DOLL_DROP:
                dollCarried = false; dollDelivered = true; dollCarrierId = -1;
                sounds.toyPickup();
                completeTask("Boneca no altar. Ela virou a cabeça... sozinha.");
                break;
            case SHED_KEY_PICKUP:
                hasShedKey = true;
                sounds.keyPickup();
                taskText = "Chave do galpão na mão: destranque a porta do galpão";
                showMessage("Chave do galpão pega",
                        "Agora destranque a porta oeste do galpão.", 4500);
                break;
            case SHED_DOOR:
                shedOpened = true;
                sounds.doorOpen(); sounds.creak();
                completeTask("Galpão destrancado. Cheiro de terra e... outra coisa.");
                break;
            case YARD_PAGE:
                yardPageTaken[c.index] = true; yardPagesGot++;
                sounds.page();
                showMessage("Página do quintal " + yardPagesGot + " de 3",
                        "“...não tranque o portão. Ele já está dentro...”", 3200);
                break;
            case CAN_PICKUP:
                carryingCan = true; canTakenIndex = c.index;
                sounds.fusePickup();
                taskText = "Lata na mão: mire pra longe e aperte USAR pra jogar";
                showMessage("Lata pega",
                        "Mire pra longe de você e aperte USAR.\nO barulho atrai ele pra lá.", 5000);
                break;
            case CAN_THROW: {
                carryingCan = false; canThrown = true;
                float fx = (float) -Math.sin(yaw), fz = (float) -Math.cos(yaw);
                thrownCanX = px + fx * 6.5f;
                thrownCanZ = pz + fz * 6.5f;
                thrownCanX = (float) Logic.clamp(thrownCanX, House.MIN_X + 0.5, House.MAX_X - 0.5);
                thrownCanZ = (float) Logic.clamp(thrownCanZ, House.MIN_Z + 0.5, House.YARD_MAX_Z - 0.5);
                thrownCanT = 2.5f;
                sounds.canClank(0.55f);
                if (monsterMode != MonsterMode.CHASE) {
                    monsterMode = MonsterMode.INVESTIGATE;
                    setMonsterTarget(thrownCanX, thrownCanZ);
                }
                completeTask("A lata bateu longe. Ele foi atrás do barulho!");
                break;
            }
            case HIDE_ENTER: {
                hideSpot = House.HIDE_SPOTS[c.index];
                float d = dist(mx, mz, px, pz);
                monsterSawEnter = monsterSeesPlayer(d);
                hidden = true;
                px = hideSpot.x; pz = hideSpot.z;
                crouched = false;
                sounds.hideSound();
                sounds.setMuffled(true);
                if (monsterSawEnter) {
                    showMessage("Ele viu você entrar!", "Ele está vindo te arrancar!", 3000);
                    sounds.growl();
                } else {
                    if (monsterMode == MonsterMode.CHASE) {
                        monsterMode = MonsterMode.INVESTIGATE;
                        investigateWait = 0;
                        setMonsterTarget(hideSpot.exitX, hideSpot.exitZ);
                    }
                    showMessage("Escondido",
                            "Ele não viu você entrar.\nFique quieto e espere ele passar.", 4200);
                }
                break;
            }
            case HIDE_EXIT:
                if (hideSpot != null) { px = hideSpot.exitX; pz = hideSpot.exitZ; }
                hidden = false;
                hideSpot = null;
                monsterSawEnter = false;
                sounds.hideSound();
                sounds.setMuffled(false);
                break;
            case NOTE: {
                String[] notes = {
                    "“Ele ouve tudo. A chave fica em: " + keySpot.room + ".\nNao corra. Não fale. Não ria.”",
                    "“Se o celular vibrar, leia rápido.\nEle muda as regras no meio.”",
                    "“Sussurro ele investiga. Grito ele persegue.\nLanterna acesa de perto entrega você.”",
                    "“Guarda-roupa, embaixo da cama, box, caixa:\nse ele não vir entrar, não acha.”",
                    "“Agachado você anda devagar,\nmas quase não faz barulho.”",
                    "“A porta só abre com a chave\ne depois das tarefas dele.”",
                    "“O quintal não e saida. A cerca esta trancada.\nMas tem baterias la fora. E o galpao...”",
                    "“Nao mexa no altar do quintal.\nA boneca muda de lugar quando troveja.”",
                };
                sounds.note();
                showMessage("Bilhete", notes[c.index % notes.length], 6500);
                break;
            }
            case EXIT:
                if (hasKey && tasksDone >= tasksTotal) {
                    if (isMultiplayer()) escapeMultiplayer();
                    else win();
                } else {
                    sounds.locked();
                    sounds.creak();
                    String falta = !hasKey ? "Esta trancada. Falta a chave."
                            : "A chave gira, mas algo segura a porta.\nFaltam "
                              + (tasksTotal - tasksDone) + " tarefa(s) dele.";
                    showMessage("Porta da frente", falta, 4500);
                    if (currentTask == null && tasksDone < tasksTotal) {
                        nextTaskAt = Math.min(nextTaskAt, timeSec + 1.5);
                    }
                }
                break;
            default:
                break;
        }
        broadcastAction(c.action, c.index);
    }

    // ---- multiplayer: eventos compartilhados ----
    private boolean isSharedAction(Action a) {
        switch (a) {
            case KEY: case FUSE: case BATTERY: case CANDLE: case PAGE:
            case TV: case WINDOW: case BREAKER: case TOY_PICKUP: case TOY_DROP:
            case PHOTO: case ALTAR_CANDLE: case GATE: case GENERATOR:
            case CURTAIN: case DOLL_PICKUP: case DOLL_DROP:
            case SHED_KEY_PICKUP: case SHED_DOOR: case YARD_PAGE:
            case CAN_PICKUP: case CAN_THROW:
                return true;
            default:
                return false;
        }
    }

    private void broadcastAction(Action a, int index) {
        if (!isMultiplayer() || net == null || !isSharedAction(a)) return;
        int eid = ++eventSeq;
        String payload = eid + "|" + a.name() + "|" + index + "|" + myId;
        if (playMode == PlayMode.MP_HOST) {
            seenEvents.add(eid);
            net.send("ACTION", payload);
        } else {
            pendingEvents.put(eid, new String[]{payload,
                    String.valueOf(System.currentTimeMillis())});
            net.send("ACTION", payload);
        }
        // Barulho da interação para o monstro cego ouvir.
        if (!localMonster) {
            net.send("NOISE", "14|" + px + "|" + pz + "|interagiu");
        }
    }

    /** Aplica ação de outro jogador no estado compartilhado (idempotente). */
    private void applySharedAction(String actionName, int index, int actorId) {
        Action a;
        try { a = Action.valueOf(actionName); }
        catch (IllegalArgumentException e) { return; }
        switch (a) {
            case KEY: hasKey = true; break;
            case FUSE: fuseTaken = true; fuseVisible = false; break;
            case BATTERY:
                if (index >= 0 && index < batteryTaken.length) batteryTaken[index] = true;
                break;
            case CANDLE:
                if (index >= 0 && index < candleLit.length && candleLit[index]) {
                    candleLit[index] = false; candlesOut++;
                }
                break;
            case PAGE:
                if (index >= 0 && index < pageTaken.length && !pageTaken[index]) {
                    pageTaken[index] = true; pagesGot++;
                }
                break;
            case TV: tvOn = false; break;
            case WINDOW:
                if (index >= 0 && index < windowClosed.length && !windowClosed[index]) {
                    windowClosed[index] = true; windowsDone++;
                }
                break;
            case BREAKER: lightsBoostUntil = timeSec + 4.5; break;
            case TOY_PICKUP: toyTaken = true; toyCarrierId = actorId; break;
            case TOY_DROP: toyDropped = true; toyCarrierId = -1; break;
            case PHOTO:
                if (index >= 0 && index < photoTaken.length && !photoTaken[index]) {
                    photoTaken[index] = true; photosGot++;
                }
                break;
            case ALTAR_CANDLE:
                if (index >= 0 && index < altarLit.length && !altarLit[index]) {
                    altarLit[index] = true; altarGot++;
                }
                break;
            case GATE: gateDone = true; break;
            case GENERATOR: generatorDone = true; lightsBoostUntil = timeSec + 6; break;
            case CURTAIN:
                if (index >= 0 && index < curtainClosed.length && !curtainClosed[index]) {
                    curtainClosed[index] = true; curtainsGot++;
                }
                break;
            case DOLL_PICKUP: dollCarrierId = actorId; break;
            case DOLL_DROP: dollDelivered = true; dollCarrierId = -1; break;
            case SHED_KEY_PICKUP: break;
            case SHED_DOOR: shedOpened = true; break;
            case YARD_PAGE:
                if (index >= 0 && index < yardPageTaken.length && !yardPageTaken[index]) {
                    yardPageTaken[index] = true; yardPagesGot++;
                }
                break;
            case CAN_PICKUP: canTakenIndex = index; break;
            case CAN_THROW: canThrown = true; break;
            default: break;
        }
        if (actorId != myId) {
            showMessage("Equipe", "Um sobrevivente fez: " + actionName, 1800);
        }
    }

    private void escapeMultiplayer() {
        if (escapedLocal || spectator) return;
        escapedLocal = true;
        spectator = true;
        flashlightOn = false;
        sounds.doorOpen(); sounds.victory();
        showMessage("Você escapou!", "Agora assista os outros (fantasma).", 5000);
        if (net != null) {
            if (playMode == PlayMode.MP_HOST) {
                escapedIds.add(myId);
                net.send("ESCAPE", String.valueOf(myId));
                checkMpEnd();
            } else {
                net.send("ESCAPE", String.valueOf(myId));
            }
        }
    }

    private void fireSonar() {
        if (!localMonster || state != State.PLAYING) return;
        if (sonar.tryFire(timeSec)) {
            sounds.sonarScream();
            if (isMultiplayer() && net != null) net.send("SONAR", String.valueOf(myId));
            if (playMode == PlayMode.TRAIN_MONSTER) {
                // Bot ouve o grito e corre (faz barulho): justo.
                botHideTimer = 0;
                emitWave(botSurvivor.x, botSurvivor.z, 16, true);
            }
            showMessage("GRITO!", "A casa apareceu por 1 segundo...", 1600);
        }
    }

    /** Onda de barulho ouvida pelo monstro cego. */
    private void emitWave(float x, float z, double noiseDb, boolean positional) {
        double d = dist(px, pz, x, z);
        double intensity = NetPlay.noiseIntensity(noiseDb, d);
        if (intensity <= 0.03) return;
        double bearing = Logic.objectiveBearingDeg(px, pz, yaw, x, z);
        waves.add(new Wave(bearing, intensity));
        if (waves.size() > 14) waves.remove(0);
        if (positional && waveSoundTimer <= 0) {
            waveSoundTimer = 0.28;
            float pan = (float) Math.sin(Math.toRadians(bearing));
            sounds.positionalNoise((float) intensity * 0.75f, pan);
        }
    }


    // ---- multiplayer: sincronização ----
    private void updateMultiplayer(double dt) {
        waveSoundTimer = Math.max(0, waveSoundTimer - dt);
        if (!isMultiplayer() || net == null || mpEnded) return;
        snapshotTimer -= dt;
        if (snapshotTimer <= 0) {
            snapshotTimer = 0.1; // 10 Hz
            int flags = (crouched ? 1 : 0) | (flashlightOn ? 2 : 0)
                    | (hidden ? 4 : 0) | (spectator ? 8 : 0)
                    | (escapedLocal ? 16 : 0)
                    | ((Math.abs(joyX) > 0.12 || Math.abs(joyY) > 0.12) ? 32 : 0);
            double noise = localMonster ? 0 : survivorNoiseDb();
            net.send("STATE", myId + "|" + px + "|" + pz + "|" + yaw + "|"
                    + flags + "|" + noise);
        }
        noiseSendTimer -= dt;
        if (!localMonster && !spectator && noiseSendTimer <= 0) {
            noiseSendTimer = 0.24;
            double noise = survivorNoiseDb();
            if (noise > 5) {
                net.send("NOISE", noise + "|" + px + "|" + pz + "|"
                        + (runHeld ? "correndo" : "passos"));
            }
        }
        if (playMode == PlayMode.MP_HOST) {
            worldTimer -= dt;
            if (worldTimer <= 0) {
                worldTimer = 1.0;
                net.send("WORLD", tasksDone + "|" + tasksTotal + "|"
                        + (currentTask == null ? -1 : currentTask.ordinal())
                        + "|" + (hasKey ? 1 : 0) + "|" + timeSec + "|" + dollSpot
                        + "|" + csvIds(escapedIds) + "|" + csvIds(capturedIds));
            }
            checkCapturesHost();
            if (timeSec > 480) checkMpEnd(); // 8 minutos
        } else {
            ackTimer -= dt;
            if (ackTimer <= 0) {
                ackTimer = 1.0;
                long now = System.currentTimeMillis();
                for (java.util.Map.Entry<Integer, String[]> e
                        : pendingEvents.entrySet()) {
                    long sent = Long.parseLong(e.getValue()[1]);
                    if (now - sent > 1200) {
                        net.send("ACTION", e.getValue()[0]); // reenvia (host deduplica)
                        e.setValue(new String[]{e.getValue()[0],
                                String.valueOf(now)});
                    }
                }
            }
        }
    }

    private static String csvIds(java.util.Set<Integer> ids) {
        if (ids.isEmpty()) return "-";
        StringBuilder sb = new StringBuilder();
        for (int id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    private void checkCapturesHost() {
        float monsterX = localMonster ? px : mx;
        float monsterZ = localMonster ? pz : mz;
        // sobreviventes remotos
        for (RemotePlayer rp : remotes.values()) {
            if (rp.monster || rp.captured || rp.escaped || !rp.connected) continue;
            if (NetPlay.captureCheck(dist(monsterX, monsterZ, rp.x, rp.z),
                    rp.hidden, rp.escaped, rp.captured)) {
                rp.captured = true;
                capturedIds.add(rp.id);
                net.send("CAPTURE", String.valueOf(rp.id));
                showMessage("Capturado!", rp.name + " foi pego pelo monstro.", 3500);
                sounds.scare();
                checkMpEnd();
            }
        }
        // host sobrevivente
        if (!localMonster && !spectator && !escapedLocal
                && NetPlay.captureCheck(dist(monsterX, monsterZ, px, pz),
                        hidden, escapedLocal, false)) {
            capturedIds.add(myId);
            net.send("CAPTURE", String.valueOf(myId));
            onLocalCaptured();
            checkMpEnd();
        }
    }

    private void onLocalCaptured() {
        spectator = true;
        flashlightOn = false;
        hidden = false;
        sounds.scare(); sounds.growl();
        if (listener != null) listener.onCaughtVibrate();
        showMessage("O monstro te pegou!",
                "Você virou fantasma espectador. Torça pelos outros!", 6000);
    }

    private void checkMpEnd() {
        if (mpEnded || playMode != PlayMode.MP_HOST) return;
        int winner = NetPlay.winner(survivorsTotal, escapedIds.size(),
                capturedIds.size(), Math.max(0, 480 - timeSec));
        if (winner == 0) return;
        mpEnded = true;
        if (net != null) net.send("END", String.valueOf(winner));
        endMultiplayer(winner);
    }

    private void endMultiplayer(int winner) {
        // winner: 1 sobreviventes, 2 monstro
        mpEnded = true;
        boolean iWon = localMonster ? winner == 2 : winner == 1;
        state = State.WIN;
        mic.stop();
        sounds.stopLoops();
        if (iWon) sounds.victory(); else sounds.scare();
        String grade = winner == 2
                ? "O monstro cego capturou todo mundo pelo barulho."
                : "Os sobreviventes escaparam da casa.";
        if (!endNotified && listener != null) {
            endNotified = true;
            listener.onGameEnd(iWon, timeSec, heardCount, maxRelDb, grade);
        }
    }

    /** Mensagens de jogo vindas da rede (MainActivity repassa). */
    public void onNetMessage(int fromId, String type, String payload) {
        if (payload == null) payload = "";
        try {
            switch (type) {
                case "STATE": {
                    String[] f = payload.split("\\|");
                    int id = Integer.parseInt(f[0]);
                    if (id == myId) break;
                    RemotePlayer rp = remotes.get(id);
                    if (rp == null) {
                        rp = new RemotePlayer();
                        rp.id = id;
                        remotes.put(id, rp);
                    }
                    rp.x = Float.parseFloat(f[1]);
                    rp.z = Float.parseFloat(f[2]);
                    rp.yaw = Float.parseFloat(f[3]);
                    int flags = Integer.parseInt(f[4]);
                    rp.crouched = (flags & 1) != 0;
                    rp.flashlight = (flags & 2) != 0;
                    rp.hidden = (flags & 4) != 0;
                    rp.escaped = (flags & 16) != 0;
                    rp.moving = (flags & 32) != 0;
                    rp.noiseDb = Float.parseFloat(f[5]);
                    rp.connected = true;
                    rp.lastSeen = timeSec;
                    if (rp.moving) rp.phase += 0.55;
                    if (playMode == PlayMode.MP_HOST && net != null) {
                        net.relay(fromId, "STATE", payload);
                    }
                    break;
                }
                case "NOISE": {
                    String[] f = payload.split("\\|");
                    double db = Double.parseDouble(f[0]);
                    float nx = Float.parseFloat(f[1]);
                    float nz = Float.parseFloat(f[2]);
                    if (localMonster) emitWave(nx, nz, db, true);
                    if (playMode == PlayMode.MP_HOST && net != null) {
                        net.relay(fromId, "NOISE", payload);
                    }
                    break;
                }
                case "ACTION": {
                    String[] f = payload.split("\\|");
                    int eid = Integer.parseInt(f[0]);
                    String action = f[1];
                    int index = Integer.parseInt(f[2]);
                    int actor = Integer.parseInt(f[3]);
                    if (playMode == PlayMode.MP_HOST) {
                        int key = actor * 100000 + eid;
                        if (!seenEvents.contains(key)) {
                            seenEvents.add(key);
                            applySharedAction(action, index, actor);
                            if (net != null) net.relay(fromId, "ACTION", payload);
                        }
                        if (net != null) net.send("ACK", eid + "|" + actor);
                    } else if (actor != myId) {
                        applySharedAction(action, index, actor);
                    }
                    break;
                }
                case "ACK": {
                    String[] f = payload.split("\\|");
                    if (f.length > 1 && Integer.parseInt(f[1]) == myId) {
                        pendingEvents.remove(Integer.parseInt(f[0]));
                    }
                    break;
                }
                case "CLAIM":
                    if (playMode == PlayMode.MP_HOST && currentTask != null
                            && Integer.parseInt(payload.trim())
                                    == currentTask.ordinal()) {
                        completeTask("Tarefa feita pela equipe!");
                    }
                    break;
                case "TASKSTART": {
                    if (playMode != PlayMode.MP_CLIENT) break;
                    String[] f = payload.split("\\|", 7);
                    int ord = Integer.parseInt(f[0]);
                    currentTask = Logic.TaskType.values()[ord];
                    claimSent = false;
                    applyCsv(pageActive, f[1]);
                    applyCsv(windowActive, f[2]);
                    applyCsv(photoActive, f[3]);
                    applyCsv(curtainActive, f[4]);
                    applyCsv(yardPageActive, f[5]);
                    // reseta contadores da tarefa nova
                    candlesOut = 0; pagesGot = 0; windowsDone = 0;
                    photosGot = 0; altarGot = 0; curtainsGot = 0; yardPagesGot = 0;
                    java.util.Arrays.fill(candleLit, true);
                    java.util.Arrays.fill(altarLit, false);
                    sustained = currentTask == Logic.TaskType.SILENCE
                            ? new Logic.SustainedTask(8)
                            : currentTask == Logic.TaskType.WHISPER
                                    || currentTask == Logic.TaskType.MIRROR
                                    ? new Logic.SustainedTask(2.5)
                            : currentTask == Logic.TaskType.HIDE
                                    ? new Logic.SustainedTask(6) : null;
                    taskText = f.length > 6 ? f[6] : "Tarefa nova da equipe";
                    sounds.notifySound();
                    showMessage("Numero desconhecido", taskText, 5500);
                    break;
                }
                case "TASKDONE": {
                    if (playMode != PlayMode.MP_CLIENT) break;
                    String[] f = payload.split("\\|", 2);
                    completeTaskRemote(Integer.parseInt(f[0]),
                            f.length > 1 ? f[1] : "Tarefa feita!");
                    break;
                }
                case "WORLD": {
                    if (playMode != PlayMode.MP_CLIENT) break;
                    String[] f = payload.split("\\|");
                    tasksDone = Integer.parseInt(f[0]);
                    tasksTotal = Integer.parseInt(f[1]);
                    if (Integer.parseInt(f[2]) == -1 && currentTask != null
                            && claimSent) {
                        // host já fechou; TASKDONE cuida do resto
                    }
                    hasKey = "1".equals(f[3]);
                    double hostTime = Double.parseDouble(f[4]);
                    if (Math.abs(hostTime - timeSec) > 2.5) timeSec = hostTime;
                    dollSpot = Integer.parseInt(f[5]);
                    break;
                }
                case "CAPTURE": {
                    int id = Integer.parseInt(payload.trim());
                    capturedIds.add(id);
                    RemotePlayer rp = remotes.get(id);
                    if (rp != null) rp.captured = true;
                    if (id == myId && !spectator) onLocalCaptured();
                    else if (id != myId) {
                        showMessage("Capturado!",
                                (rp != null ? rp.name : "Um sobrevivente")
                                        + " foi pego pelo monstro.", 3500);
                        sounds.scare();
                    }
                    break;
                }
                case "ESCAPE": {
                    int id = Integer.parseInt(payload.trim());
                    escapedIds.add(id);
                    RemotePlayer rp = remotes.get(id);
                    if (rp != null) rp.escaped = true;
                    if (playMode == PlayMode.MP_HOST) {
                        if (net != null) net.relay(fromId, "ESCAPE", payload);
                        checkMpEnd();
                    } else if (id != myId) {
                        showMessage("Ele escapou!",
                                (rp != null ? rp.name : "Um sobrevivente")
                                        + " saiu da casa.", 3500);
                    }
                    break;
                }
                case "SONAR":
                    if (!localMonster) {
                        sounds.growl();
                        showMessage("Ele gritou!",
                                "O monstro cego está procurando vocês pelo som.", 3000);
                    }
                    if (playMode == PlayMode.MP_HOST && net != null) {
                        net.relay(fromId, "SONAR", payload);
                    }
                    break;
                case "END":
                    endMultiplayer(Integer.parseInt(payload.trim()));
                    break;
                default:
                    break;
            }
        } catch (RuntimeException ignored) {
            // Mensagem malformada nunca derruba o jogo.
        }
    }

    public void onNetDisconnected(String message) {
        mpStatus = message;
        if (state == State.PLAYING && isMultiplayer() && !mpEnded) {
            showMessage("Conexão caiu", message, 6000);
            if (playMode == PlayMode.MP_CLIENT) {
                mpEnded = true;
                state = State.WIN;
                mic.stop(); sounds.stopLoops();
                if (!endNotified && listener != null) {
                    endNotified = true;
                    listener.onGameEnd(false, timeSec, heardCount, maxRelDb,
                            "A conexão com a sala caiu: " + message);
                }
            }
        }
    }

    // ---- bots de treino ----
    private void botGoTo(float tx, float tz) {
        botPath.clear();
        int from = House.nearestNode(botSurvivor.x, botSurvivor.z);
        int to = House.nearestNode(tx, tz);
        java.util.List<Integer> nodes = House.path(from, to);
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) botPath.add(House.doorBetween(nodes.get(i - 1), nodes.get(i)));
            botPath.add(new float[]{House.NODES[nodes.get(i)][0],
                    House.NODES[nodes.get(i)][1]});
        }
        botPath.add(new float[]{tx, tz});
    }

    private void updateBotSurvivor(double dt) {
        if (botSurvivor.captured || botSurvivor.escaped || mpEnded) return;
        float dMonster = dist(px, pz, botSurvivor.x, botSurvivor.z);
        // Captura: encostou, pegou (escondido só se ele conseguiu se esconder).
        if (NetPlay.captureCheck(dMonster, botSurvivor.hidden, false, false)) {
            botSurvivor.captured = true;
            mpEnded = true;
            sounds.scare();
            state = State.WIN;
            if (!endNotified && listener != null) {
                endNotified = true;
                listener.onGameEnd(true, timeSec, heardCount, maxRelDb,
                        "Você capturou o bot pelo barulho! Pronto pro multiplayer de verdade.");
            }
            return;
        }
        botTaskTimer -= dt;
        if (botTaskTimer <= 0) {
            botTasks++;
            botTaskTimer = 30;
            showMessage("O bot fez uma tarefa",
                    "Ele já fez " + botTasks + " de 4. Capture antes que escape!",
                    3200);
            if (botTasks >= 4) botGoTo(House.EXIT_X, House.EXIT_Z + 0.8f);
        }
        if (botTasks >= 4 && dist(botSurvivor.x, botSurvivor.z,
                House.EXIT_X, House.EXIT_Z) < 1.2f) {
            botSurvivor.escaped = true;
            mpEnded = true;
            state = State.WIN;
            if (!endNotified && listener != null) {
                endNotified = true;
                listener.onGameEnd(false, timeSec, heardCount, maxRelDb,
                        "O bot escapou em silêncio. Ouça melhor os passos dele.");
            }
            return;
        }
        boolean fleeing = dMonster < 5.5f;
        botHideTimer = Math.max(0, botHideTimer - dt);
        if (fleeing && botHideTimer <= 0 && rnd.nextFloat() < 0.01f) {
            botHideTimer = 4;
            botSurvivor.hidden = true;
        }
        if (botHideTimer <= 0) botSurvivor.hidden = false;
        if (botPath.isEmpty() && !botSurvivor.hidden) {
            int node = rnd.nextInt(House.NODES.length);
            botGoTo(House.NODES[node][0], House.NODES[node][1]);
        }
        botSurvivor.moving = false;
        if (!botSurvivor.hidden) {
            float[] wp = botPath.peek();
            if (wp != null) {
                float dx = wp[0] - botSurvivor.x, dz = wp[1] - botSurvivor.z;
                float d = (float) Math.hypot(dx, dz);
                if (d < 0.55f) botPath.poll();
                else {
                    float speed = fleeing ? 3.55f : 2.15f;
                    float[] np = Logic.moveCircle(botSurvivor.x, botSurvivor.z,
                            dx / d * speed * (float) dt,
                            dz / d * speed * (float) dt, 0.32f, House.COLLISION);
                    botSurvivor.x = np[0]; botSurvivor.z = np[1];
                    botSurvivor.yaw = (float) Math.atan2(-dx, -dz);
                    botSurvivor.moving = true;
                    botSurvivor.phase += dt * (fleeing ? 11 : 7.5);
                }
            }
        }
        botSurvivor.crouched = botSurvivor.hidden;
        botSurvivor.flashlight = !botSurvivor.hidden;
        botSurvivor.noiseDb = botSurvivor.hidden ? 2
                : fleeing ? 19 : botSurvivor.moving ? 10 : 4;
        botNoiseTimer -= dt;
        if (botNoiseTimer <= 0) {
            botNoiseTimer = 0.3;
            emitWave(botSurvivor.x, botSurvivor.z, botSurvivor.noiseDb, true);
        }
        monsterDist = dMonster;
    }

    private void updateBotMonster(double dt) {
        trackPlayerStill(dt);
        // Monstro cego bot: só ouve. Sem visão, sem lanterna entregando.
        double noise = survivorNoiseDb();
        float dPlayer = dist(mx, mz, px, pz);
        botHearCooldown = Math.max(0, botHearCooldown - dt);
        int botLvl = spectator ? 0
                : Logic.botNoiseLevel(difficulty, noise, dPlayer);
        if (botLvl == 2 && botHearCooldown <= 0) {
            botHearCooldown = 1.2;
            monsterMode = MonsterMode.CHASE;
            lastNoiseX = px; lastNoiseZ = pz;
            setMonsterTarget(px, pz);
            loseTimer = 0;
            sounds.growl();
            showMessage("Ele ouviu você!", "O monstro cego vem pelo barulho.", 2200);
        } else if (botLvl == 1 && monsterMode == MonsterMode.PATROL) {
            // Barulho fraco: área aproximada, não GPS (0.6.3).
            monsterMode = MonsterMode.INVESTIGATE;
            float[] hp = Logic.heardPoint(mx, mz, px, pz, false,
                    rnd.nextDouble() * 2 - 1);
            setMonsterTarget(hp[0], hp[1]);
            investigateWait = 0;
        }
        botSonarTimer -= dt;
        if (botSonarTimer <= 0) {
            botSonarTimer = 17;
            sounds.sonarScream();
            showMessage("Ele gritou!", "Sonar: se você fizer barulho agora, ele sabe onde.", 2800);
            if (!spectator && Logic.botNoiseLevel(difficulty, noise, dPlayer) > 0) {
                monsterMode = MonsterMode.CHASE;
                setMonsterTarget(px, pz);
                loseTimer = 0;
            }
        }
        float speed = monsterMode == MonsterMode.CHASE
                ? Logic.monsterChaseSpeed(difficulty)
                : monsterMode == MonsterMode.INVESTIGATE
                        ? Logic.monsterInvestigateSpeed(difficulty)
                        : Logic.monsterPatrolSpeed(difficulty);
        if (monsterMode == MonsterMode.CHASE) {
            loseTimer += dt;
            if (loseTimer > Logic.monsterLoseTrailSeconds(difficulty)) {
                monsterMode = MonsterMode.INVESTIGATE;
                investigateWait = 0;
            }
        } else if (monsterMode == MonsterMode.INVESTIGATE
                && monsterNav.isEmpty()) {
            investigateWait += dt;
            if (investigateWait > 2.5) monsterMode = MonsterMode.PATROL;
        }
        if (monsterMode == MonsterMode.PATROL && monsterNav.isEmpty()) {
            int node = rnd.nextInt(House.NODES.length);
            setMonsterTarget(House.NODES[node][0], House.NODES[node][1]);
        }
        // Mesma navegação do solo (0.6.2): contorna, agarra no canto
        // se ouviu e o jogador ficou parado, ou desiste — sem travar.
        boolean safeHidden = hidden && Logic.hiddenIsSafe(monsterSawEnter);
        boolean canGrab = monsterMode == MonsterMode.CHASE && !safeHidden
                && playerStillTime > 0.7;
        stepMonster(dt, speed, canGrab);
    }

    private void win() {
        state = State.WIN;
        mic.stop();
        sounds.stopLoops();
        sounds.setMuffled(false);
        sounds.doorOpen();
        sounds.victory();
        notifyEnd(true);
    }

    private void caught() {
        if (state != State.PLAYING) return;
        state = State.CAUGHT;
        scareTimer = 1.35;
        scareFlash = 1f;
        mic.stop();
        sounds.stopLoops();
        sounds.setMuffled(false);
        sounds.scare();
        sounds.growl();
        if (listener != null) listener.onCaughtVibrate();
        // Tela final só depois do jumpscare (update do estado CAUGHT).
    }

    private void notifyEnd(boolean win) {
        if (endNotified || listener == null) return;
        endNotified = true;
        listener.onGameEnd(win, timeSec, heardCount, maxRelDb,
                Logic.grade(timeSec, heardCount, maxRelDb));
    }

    // ================= renderização =================
    private static final String VERT =
            "attribute vec3 aPos; attribute vec3 aNormal; attribute vec4 aColor;\n" +
            "uniform mat4 uMvp; uniform mat4 uModel;\n" +
            "varying vec3 vPos; varying vec3 vNormal; varying vec4 vColor;\n" +
            "void main(){ vec4 wp=uModel*vec4(aPos,1.0); vPos=wp.xyz;\n" +
            " vNormal=mat3(uModel)*aNormal; vColor=aColor;\n" +
            " gl_Position=uMvp*wp; }";
    private static final String FRAG =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" +
            "varying vec3 vPos; varying vec3 vNormal; varying vec4 vColor;\n" +
            "uniform vec3 uCamPos; uniform vec3 uCamDir; uniform float uFlicker;\n" +
            "uniform float uFlash; uniform float uDark; uniform float uAmbient;\n" +
            "uniform float uLightning; uniform float uFlashRange; uniform float uOutdoor;\n" +
            "uniform vec3 uCandles[4]; uniform float uCandleOn[4];\n" +
            "uniform vec3 uLamps[6]; uniform float uLampOn[6];\n" +
            "uniform vec3 uObjective; uniform float uObjectiveOn;\n" +
            "uniform float uBlind; uniform float uSonar; uniform float uQuality;\n" +
            "uniform float uMenu; uniform float uMenuEyes; uniform float uBrightness;\n" +
            "float hash(vec3 p){ return fract(sin(dot(p,vec3(12.9898,78.233,37.719)))*43758.5453); }\n" +
            "float hash2(vec2 p){ return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453); }\n" +
            "float vnoise(vec2 p){ vec2 i=floor(p); vec2 f=fract(p); f=f*f*(3.0-2.0*f);\n" +
            " return mix(mix(hash2(i),hash2(i+vec2(1,0)),f.x),mix(hash2(i+vec2(0,1)),hash2(i+vec2(1,1)),f.x),f.y); }\n" +
            "void main(){\n" +
            " vec3 toFrag=vPos-uCamPos; float dist=length(toFrag); vec3 dir=toFrag/max(dist,0.001);\n" +
            " float aimDot=dot(dir,uCamDir);\n" +
            " float cone=smoothstep(0.80,0.95,aimDot);\n" +
            " float spill=smoothstep(0.35,0.85,aimDot);\n" +
            " float hotspot=smoothstep(0.955,0.995,aimDot);\n" +
            " float atten=1.0/(1.0+0.03*dist+0.014*dist*dist);\n" +
            " atten*=1.0-smoothstep(uFlashRange,uFlashRange+2.0,dist)*0.92;\n" +
            " vec3 n=normalize(vNormal);\n" +
            " float diff=max(dot(n,-dir),0.0);\n" +
            " vec3 refl=reflect(dir,n);\n" +
            " float spec=pow(max(dot(refl,-dir),0.0),28.0)*0.12;\n" +
            " float moon=max(dot(n,normalize(vec3(0.35,0.8,-0.45))),0.0)\n" +
            "   *(0.05+0.16*uOutdoor)*uDark;\n" +
            " float bolt=max(dot(n,normalize(vec3(-0.4,0.85,0.35))),0.0)*uLightning\n" +
            "   *(0.25+0.75*uOutdoor);\n" +
            " float light=uAmbient + 0.013*uDark + moon + bolt\n" +
            "   + uFlash*cone*atten*(0.12+1.45*diff+spec)*uFlicker\n" +
            "   + uFlash*hotspot*atten*0.65*uFlicker\n" +
            "   + uFlash*spill*atten*0.22*(0.3+diff)*uFlicker;\n" +
            // Menu escuro (0.5.3, pedido do Davi): casa e monstro
            // mergulhados no preto, só os olhos vermelhos aparecem.
            // Sem luz de cinema; o relâmpago ocasional (bolt) revela a
            // silhueta por um instante. No gameplay uMenu=0 e nada muda.
            " light*=1.0-uMenu*0.94;\n" +
            " for(int i=0;i<4;i++){\n" +
            "   vec3 cd=uCandles[i]-vPos; float cdist=length(cd);\n" +
            "   float ca=uCandleOn[i]/(1.0+0.85*cdist*cdist);\n" +
            "   light+=ca*max(dot(n,cd/max(cdist,0.001)),0.0)*1.05;\n" +
            " }\n" +
            " if(uQuality>0.5){ for(int i=0;i<6;i++){\n" +
            "   vec3 ld=uLamps[i]-vPos; float ldist=length(ld);\n" +
            "   float la=uLampOn[i]/(1.0+0.55*ldist*ldist);\n" +
            "   light+=la*max(dot(n,ld/max(ldist,0.001)),0.0)*0.85;\n" +
            " } }\n" +
            " vec3 od=uObjective-vPos; float odist=length(od);\n" +
            " light+=uObjectiveOn/(1.0+2.6*odist*odist)\n" +
            "   *max(dot(n,od/max(odist,0.001)),0.0)*0.9;\n" +
            // 0.6.3: detalhe contínuo (value noise interpolado) em vez
            // de blocos floor() de 7 cm que liam como baixa resolução.
            // UV pela face: parede, chão e teto ganham grão próprio;
            // detalhe fino some com a distância pra não cintilar.
            " vec2 suv=abs(n.y)>0.7 ? vPos.xz : (abs(n.x)>abs(n.z) ? vPos.zy : vPos.xy);\n" +
            " float fade=exp(-dist*0.10);\n" +
            " float fine=vnoise(suv*36.0)*0.55+vnoise(suv*13.0)*0.45;\n" +
            " float grain=0.90+0.20*mix(0.5,fine,fade);\n" +
            " float stain=0.86+0.28*vnoise(suv*1.7+7.3);\n" +
            " float ao=0.55+0.45*smoothstep(0.0,0.85,vPos.y);\n" +
            " vec3 base=vColor.rgb*grain*stain*ao;\n" +
            " if(abs(n.y)>0.7){ float board=fract(vPos.x/0.655);\n" +
            "   float seam=smoothstep(0.0,0.05,board)*smoothstep(1.0,0.95,board);\n" +
            "   float lines=vnoise(vec2(vPos.x*3.0,vPos.z*42.0));\n" +
            "   base*=0.82+0.18*seam; base*=0.94+0.12*lines*fade; }\n" +
            " else { base*=0.97+0.06*sin(suv.x*17.0); }\n" +
            " float wet=uOutdoor*pow(max(dot(refl,-dir),0.0),42.0)*0.22;\n" +
            " float fog=exp(-dist*0.052);\n" +
            " float emissive=vColor.a;\n" +
            " if(uMenu>0.5) emissive=emissive>1.2 ? emissive*uMenuEyes\n" +
            "   : emissive*0.03;\n" +
            " vec3 col=(base*(light+wet)+vColor.rgb*emissive)*uBrightness;\n" +
            // Tonemap suave: lanterna de perto não estoura janela azul,
            // cadeira rosa nem bilhete pra branco (prints da 0.6.2).
            " col=col/(1.0+col*0.42)*1.18;\n" +
            " col=mix(vec3(0.008,0.009,0.014),col,fog);\n" +
            " if(uBlind>0.5){\n" +
            "   float fres=pow(1.0-abs(dot(n,-dir)),2.0);\n" +
            "   float sfade=exp(-dist*0.11);\n" +
            "   col=vec3(0.10,0.35,0.75)*(fres*1.6+0.10)*uSonar*sfade;\n" +
            "   if(vColor.a>1.2) col=vec3(1.0,0.16,0.10)*uSonar*sfade*1.4;\n" +
            " }\n" +
            " gl_FragColor=vec4(col,1.0);\n" +
            "}";

    private int program, aPos, aNormal, aColor, uMvp, uModel, uCamPos, uCamDir;
    private int uFlicker, uFlash, uDark, uAmbient, uCandles, uCandleOn, uLamps, uLampOn;
    private int uLightning, uFlashRange, uOutdoor;
    private int uObjective, uObjectiveOn, uBlind, uSonar, uQuality, uMenu, uMenuEyes, uBrightness;
    private float[] objectiveUniform; // {x,y,z,on} calculado no buildDynamic
    private final float[] modelMat = new float[16];
    private static final float[] IDENTITY = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private final float[] proj = new float[16], view = new float[16], mvp = new float[16];

    private static final class Chunk {
        FloatBuffer buffer; int verts;
        float minX, maxX, minZ, maxZ; // bounds reais (0.6.3)
    }
    private final List<Chunk> staticChunks = new ArrayList<>();

    private static int compileShader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    /** Buffer de vértices reutilizável: zero alocação por frame (0.5.0). */
    private static final class Dyn {
        float[] data = new float[60000];
        int n;
        void clear() { n = 0; }
        void add(float v) {
            if (n == data.length) {
                float[] bigger = new float[data.length * 2];
                System.arraycopy(data, 0, bigger, 0, n);
                data = bigger;
            }
            data[n++] = v;
        }
    }
    private final Dyn dynBuf = new Dyn();
    private FloatBuffer dynFloatBuffer;

    /** Caixa (36 vertices), com rotacao Y/Z opcional da RBox. */
    private static void addBox(Dyn out, House.RBox b) {
        if (b.rotY != 0f || b.rotZ != 0f) {
            addRotBox(out, b.cx, b.cy, b.cz, b.sx, b.sy, b.sz, b.rotY, b.rotZ,
                    b.r, b.g, b.b, b.emissive);
            return;
        }
        float x0 = b.cx - b.sx / 2, x1 = b.cx + b.sx / 2;
        float y0 = b.cy - b.sy / 2, y1 = b.cy + b.sy / 2;
        float z0 = b.cz - b.sz / 2, z1 = b.cz + b.sz / 2;
        float[][] faces = {
            {x1,y0,z1, x1,y0,z0, x1,y1,z0, x1,y0,z1, x1,y1,z0, x1,y1,z1, 1,0,0},
            {x0,y0,z0, x0,y0,z1, x0,y1,z1, x0,y0,z0, x0,y1,z1, x0,y1,z0, -1,0,0},
            {x0,y1,z1, x1,y1,z1, x1,y1,z0, x0,y1,z1, x1,y1,z0, x0,y1,z0, 0,1,0},
            {x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z0, x1,y0,z1, x0,y0,z1, 0,-1,0},
            {x0,y0,z1, x1,y0,z1, x1,y1,z1, x0,y0,z1, x1,y1,z1, x0,y1,z1, 0,0,1},
            {x1,y0,z0, x0,y0,z0, x0,y1,z0, x1,y0,z0, x0,y1,z0, x1,y1,z0, 0,0,-1},
        };
        for (float[] f : faces) {
            for (int v = 0; v < 6; v++) {
                out.add(f[v * 3]); out.add(f[v * 3 + 1]); out.add(f[v * 3 + 2]);
                out.add(f[18]); out.add(f[19]); out.add(f[20]);
                out.add(b.r); out.add(b.g); out.add(b.b); out.add(b.emissive);
            }
        }
    }

    private static FloatBuffer toBuffer(Dyn data) {
        FloatBuffer buf = ByteBuffer.allocateDirect(data.n * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        buf.put(data.data, 0, data.n);
        buf.position(0);
        return buf;
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, compileShader(GLES20.GL_VERTEX_SHADER, VERT));
        GLES20.glAttachShader(program, compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG));
        GLES20.glLinkProgram(program);
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aNormal = GLES20.glGetAttribLocation(program, "aNormal");
        aColor = GLES20.glGetAttribLocation(program, "aColor");
        uMvp = GLES20.glGetUniformLocation(program, "uMvp");
        uModel = GLES20.glGetUniformLocation(program, "uModel");
        uCamPos = GLES20.glGetUniformLocation(program, "uCamPos");
        uCamDir = GLES20.glGetUniformLocation(program, "uCamDir");
        uFlicker = GLES20.glGetUniformLocation(program, "uFlicker");
        uFlash = GLES20.glGetUniformLocation(program, "uFlash");
        uDark = GLES20.glGetUniformLocation(program, "uDark");
        uAmbient = GLES20.glGetUniformLocation(program, "uAmbient");
        uCandles = GLES20.glGetUniformLocation(program, "uCandles");
        uCandleOn = GLES20.glGetUniformLocation(program, "uCandleOn");
        uLightning = GLES20.glGetUniformLocation(program, "uLightning");
        uFlashRange = GLES20.glGetUniformLocation(program, "uFlashRange");
        uOutdoor = GLES20.glGetUniformLocation(program, "uOutdoor");
        uObjective = GLES20.glGetUniformLocation(program, "uObjective");
        uObjectiveOn = GLES20.glGetUniformLocation(program, "uObjectiveOn");
        uBlind = GLES20.glGetUniformLocation(program, "uBlind");
        uSonar = GLES20.glGetUniformLocation(program, "uSonar");
        uQuality = GLES20.glGetUniformLocation(program, "uQuality");
        uMenu = GLES20.glGetUniformLocation(program, "uMenu");
        uMenuEyes = GLES20.glGetUniformLocation(program, "uMenuEyes");
        uBrightness = GLES20.glGetUniformLocation(program, "uBrightness");
        uLamps = GLES20.glGetUniformLocation(program, "uLamps");
        uLampOn = GLES20.glGetUniformLocation(program, "uLampOn");
        // Geometria estatica em blocos por área: culling por distancia.
        Map<Long, Dyn> byChunk = new HashMap<>();
        Map<Long, float[]> bounds = new HashMap<>();
        for (House.RBox b : House.STATIC) {
            long key;
            if (b.sx > 8f || b.sz > 8f) { key = Long.MIN_VALUE; }
            else {
                int gx = (int) Math.floor((b.cx - House.MIN_X) / 6.5f);
                int gz = (int) Math.floor((b.cz - House.MIN_Z) / 6.7f);
                key = gx * 100L + gz;
            }
            Dyn list = byChunk.get(key);
            if (list == null) {
                list = new Dyn();
                byChunk.put(key, list);
                bounds.put(key, new float[]{1e9f, -1e9f, 1e9f, -1e9f});
            }
            addBox(list, b);
            float[] bb = bounds.get(key);
            float ex = (b.rotY != 0f || b.rotZ != 0f)
                    ? 0.5f * (float) Math.hypot(b.sx, b.sz) : b.sx / 2f;
            float ez = (b.rotY != 0f || b.rotZ != 0f)
                    ? 0.5f * (float) Math.hypot(b.sx, b.sz) : b.sz / 2f;
            bb[0] = Math.min(bb[0], b.cx - ex);
            bb[1] = Math.max(bb[1], b.cx + ex);
            bb[2] = Math.min(bb[2], b.cz - ez);
            bb[3] = Math.max(bb[3], b.cz + ez);
        }
        staticChunks.clear();
        for (Map.Entry<Long, Dyn> e : byChunk.entrySet()) {
            Chunk ch = new Chunk();
            ch.buffer = toBuffer(e.getValue());
            ch.verts = e.getValue().n / 10;
            float[] bb = bounds.get(e.getKey());
            ch.minX = bb[0]; ch.maxX = bb[1]; ch.minZ = bb[2]; ch.maxZ = bb[3];
            staticChunks.add(ch);
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glClearColor(0.005f, 0.005f, 0.009f, 1f);
        lastFrameNs = System.nanoTime();
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        GLES20.glViewport(0, 0, w, h);
        float aspect = (float) w / Math.max(1, h);
        Matrix.perspectiveM(proj, 0, 74f, aspect, 0.08f, 55f);
    }

    private void drawBuffer(FloatBuffer buf, int verts) {
        buf.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 40, buf);
        buf.position(3);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 40, buf);
        buf.position(6);
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, 40, buf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, verts);
    }

    /** Monstro cego (multiplayer/treino): tela preta + sonar. */
    boolean blindMode() { return localMonster && state == State.PLAYING; }
    float sonarReveal() {
        return sonar != null && sonar.revealing(timeSec) ? 1f : 0f;
    }

    private float hideEyeY() {
        if (hideSpot == null) return 1.3f;
        if (hideSpot.name.contains("cama")) return 0.55f;
        if (hideSpot.name.contains("caixa")) return 0.95f;
        if (hideSpot.name.contains("box")) return 1.5f;
        return 1.45f;
    }

    @Override public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        double rawDt = (now - lastFrameNs) / 1e9;
        double dt = Math.min(0.05, rawDt);
        lastFrameNs = now;
        if (rawDt > 0.001 && rawDt < 0.5) {
            fpsEma = fpsEma * 0.92 + (1.0 / rawDt) * 0.08;
            fpsNow = (int) Math.round(fpsEma);
        }
        governorTimer += dt;
        if (qualityAuto && governorTimer > 2.0 && state == State.PLAYING) {
            governorTimer = 0;
            qualityLevel = Logic.governedQuality(qualityLevel, fpsEma, true);
            leveQuality = qualityLevel == 0;
        }
        update(dt);
        long frameMs = (System.nanoTime() - now) / 1000000;
        // Teto ~58 FPS: o teto antigo de 30 ms travava o jogo em
        // ~25-30 FPS e impedia o governador de subir a qualidade.
        if (frameMs < 17) {
            try { Thread.sleep(17 - frameMs); } catch (InterruptedException ignored) {}
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        boolean menu = state == State.IDLE;
        double menuT = System.currentTimeMillis() / 1000.0;
        float targetEye = hidden ? hideEyeY() : crouched ? 1.02f : 1.62f;
        eyeSmooth += (targetEye - eyeSmooth) * Math.min(1f, (float) dt * 8f);
        float bobAmp = reduceBob ? 0.25f : 1f;
        float bob = (float) Math.sin(bobPhase) * (crouched ? 0.016f : 0.034f) * bobAmp;
        float eyeY = menu ? 1.62f : eyeSmooth + bob;
        float sway = (float) Math.cos(bobPhase * 0.5) * 0.02f * bobAmp;
        // Menu: dolly/pan lentos de cinema, sem sair do lugar.
        boolean hallucinating = !menu && timeSec < hallucinationUntil;
        float camYaw = menu ? yaw + (float) Math.sin(menuT * 0.10) * 0.055f
                : hallucinating ? yaw + (float) Math.sin(menuT * 2.6) * 0.035f
                : yaw;
        float camPitch = menu ? pitch + (float) Math.sin(menuT * 0.07 + 1.2) * 0.02f
                : hallucinating ? pitch + (float) Math.sin(menuT * 3.1) * 0.028f
                : pitch;
        float camX = px + (float) Math.cos(yaw) * sway
                + (menu ? (float) Math.sin(menuT * 0.05) * 0.22f : 0f);
        float camZ = pz - (float) Math.sin(yaw) * sway
                + (menu ? (float) Math.cos(menuT * 0.04) * 0.16f : 0f);
        if (!menu && monsterMode == MonsterMode.CHASE && monsterDist < 4f) {
            camX += (rnd.nextFloat() - 0.5f) * 0.02f;
            eyeY += (rnd.nextFloat() - 0.5f) * 0.02f;
        }
        if (state == State.CAUGHT) {
            camX += (rnd.nextFloat() - 0.5f) * 0.09f * scareFlash;
            eyeY += (rnd.nextFloat() - 0.5f) * 0.09f * scareFlash;
            camZ += (rnd.nextFloat() - 0.5f) * 0.09f * scareFlash;
        }
        float sinY = (float) Math.sin(camYaw), cosY = (float) Math.cos(camYaw);
        float sinP = (float) Math.sin(camPitch), cosP = (float) Math.cos(camPitch);
        float dirX = -sinY * cosP, dirY = sinP, dirZ = -cosY * cosP;
        float upX = (float) Math.sin(camRoll) * (float) Math.cos(yaw);
        float upZ = -(float) Math.sin(camRoll) * (float) Math.sin(yaw);
        Matrix.setLookAtM(view, 0, camX, eyeY, camZ,
                camX + dirX, eyeY + dirY, camZ + dirZ,
                upX, (float) Math.cos(camRoll), upZ);
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0);

        GLES20.glUseProgram(program);
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0);
        GLES20.glUniform3f(uCamPos, camX, eyeY, camZ);
        GLES20.glUniform3f(uCamDir, dirX, dirY, dirZ);
        float flicker = 1f;
        if (battery < 22f && rnd.nextFloat() < 0.10f) flicker = 0.45f;
        else if (rnd.nextFloat() < 0.012f) flicker = 0.55f;
        if (monsterMode == MonsterMode.CHASE && rnd.nextFloat() < 0.05f) flicker = 0.7f;
        GLES20.glUniform1f(uFlicker, flicker);
        GLES20.glUniform1f(uFlash, (!menu && flashlightOn) ? 1f : 0f);
        GLES20.glUniform1f(uLightning, menu ? menuLightning(menuT)
                : (float) lightning * 0.85f);
        float flashRange = Logic.rayHitDistance(camX, camZ, dirX, dirZ, 18f,
                House.LOS_BLOCKERS);
        GLES20.glUniform1f(uFlashRange, flashRange + 0.6f);
        GLES20.glUniform1f(uOutdoor, pz > House.MAX_Z - 0.4f ? 1f : 0f);
        // Menu bem escuro (0.5.3): quase preto, só os olhos vermelhos
        // do monstro (pulsando/piscando). Gameplay intacto.
        double eyeAdapt = menu ? 0.0 : Logic.eyeAdaptation(darkSeconds);
        GLES20.glUniform1f(uDark, menu ? 0.35f
                : (float) (Logic.darknessFactor(effDiff())
                        * (1.0 + 0.35 * eyeAdapt)));
        GLES20.glUniform1f(uAmbient, menu ? 0f
                : (float) (Logic.ambientLight(effDiff())
                        + eyeAdapt * Logic.eyeAdaptAmbientBoost(effDiff())));
        // Brilho só no gameplay: menu escuro só olhos não muda.
        GLES20.glUniform1f(uBrightness, menu ? 1f : brightness);
        GLES20.glUniform1f(uMenu, menu ? 1f : 0f);
        GLES20.glUniform1f(uMenuEyes, menu ? menuEyeGlow(menuT) : 1f);
        float[] candlePos = new float[12];
        float[] candleOn = new float[4];
        for (int i = 0; i < 4; i++) {
            candlePos[i * 3] = House.CANDLES[i][0];
            candlePos[i * 3 + 1] = 1.12f;
            candlePos[i * 3 + 2] = House.CANDLES[i][1];
            float candleBase = menu ? 0.10f
                    : 0.85f * Logic.candleIntensityScale(effDiff());
            candleOn[i] = candleLit[i]
                    ? candleBase + rnd.nextFloat() * (menu ? 0.04f : 0.3f) : 0f;
        }
        GLES20.glUniform3fv(uCandles, 4, candlePos, 0);
        GLES20.glUniform1fv(uCandleOn, 4, candleOn, 0);
        float[] lampPos = new float[18];
        float[] lampOn = new float[6];
        boolean boost = timeSec < lightsBoostUntil;
        for (int i = 0; i < 6; i++) {
            lampPos[i * 3] = House.CEILING_LIGHTS[i][0];
            lampPos[i * 3 + 1] = 2.72f;
            lampPos[i * 3 + 2] = House.CEILING_LIGHTS[i][1];
            int mode = (int) House.CEILING_LIGHTS[i][2];
            if (menu) lampOn[i] = mode == 1 ? 0.02f
                    : (rnd.nextFloat() < 0.16f ? 0.05f : 0.008f);
            else if (boost) lampOn[i] = 1.5f;
            else {
                // 0.6.0: Fácil todas acesas; Médio algumas; Difícil/
                // Pesadelo apagadas (breu, só lanterna/velas/lua fraca).
                float base = Logic.lampBaseIntensity(effDiff(), mode);
                lampOn[i] = mode == 1 ? base
                        : (rnd.nextFloat() < 0.16f ? base * 4f : base);
            }
        }
        GLES20.glUniform3fv(uLamps, 6, lampPos, 0);
        GLES20.glUniform1fv(uLampOn, 6, lampOn, 0);
        float[] objU = menu ? null : objectiveUniform;
        if (menu) {
            // Sem luz local no monstro do menu (0.5.3): só os olhos.
            GLES20.glUniform1f(uObjectiveOn, 0f);
        } else if (objU != null) {
            GLES20.glUniform3f(uObjective, objU[0], objU[1], objU[2]);
            GLES20.glUniform1f(uObjectiveOn, objU[3]);
        } else {
            GLES20.glUniform1f(uObjectiveOn, 0f);
        }
        GLES20.glUniform1f(uBlind, blindMode() ? 1f : 0f);
        GLES20.glUniform1f(uSonar, sonarReveal());
        GLES20.glUniform1f(uQuality, qualityLevel);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glEnableVertexAttribArray(aColor);

        // Estrutura (parede/chão/teto/porta) nunca some no gráfico
        // baixo: culling conservador pelos bounds reais do bloco —
        // só corta bloco inteiro atrás da câmera ou longe demais.
        GLES20.glUniformMatrix4fv(uModel, 1, false, IDENTITY, 0);
        for (Chunk ch : staticChunks) {
            if (!Logic.staticChunkVisible(camX, camZ, dirX, dirZ,
                    ch.minX, ch.maxX, ch.minZ, ch.maxZ, qualityLevel)) continue;
            drawBuffer(ch.buffer, ch.verts);
        }

        float modelCull = Logic.modelCullDistance(qualityLevel);
        for (House.ModelPlace place : House.PLACEMENTS) {
            float d = dist(camX, camZ, place.x, place.z);
            if (d > modelCull) continue;
            if (place.detail && d > Logic.detailCullDistance(qualityLevel)) continue;
            if (d > 4.0f) {
                float dot = ((place.x - camX) * dirX + (place.z - camZ) * dirZ) / d;
                if (dot < -0.55f) continue;
            }
            ModelMesh mesh = models.get(place.model);
            if (mesh == null) continue;
            double animT = System.currentTimeMillis() / 1000.0;
            float animRotY = place.rotY, animRotZ = 0f, animY = place.y;
            switch (place.model) {
                case "ceilingFan":
                    animRotY += (float) (animT * 2.6);
                    break;
                case "playSwing":
                    animRotZ = (float) Math.sin(animT * 1.15) * 0.045f;
                    break;
                case "playSeesaw":
                    animRotZ = (float) Math.sin(animT * 0.9 + 1.3) * 0.05f;
                    break;
                case "playHorse":
                    animY += (float) Math.abs(Math.sin(animT * 1.6)) * 0.03f;
                    animRotZ = (float) Math.sin(animT * 1.6) * 0.04f;
                    break;
                case "pottedPlant": case "plantSmall1":
                case "plantSmall2": case "plantSmall3":
                    animRotZ = (float) Math.sin(animT * 1.3 + place.x) * 0.02f;
                    break;
                default:
                    break;
            }
            Matrix.setIdentityM(modelMat, 0);
            Matrix.translateM(modelMat, 0, place.x, animY, place.z);
            Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(animRotY), 0f, 1f, 0f);
            if (animRotZ != 0f) {
                Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(animRotZ), 0f, 0f, 1f);
            }
            Matrix.scaleM(modelMat, 0, place.scale, place.scale, place.scale);
            GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
            drawBuffer(mesh.buffer, mesh.verts);
        }
        GLES20.glUniformMatrix4fv(uModel, 1, false, IDENTITY, 0);

        // Ursinho da tarefa: modelo real, some do sofa ao pegar, aparece
        // na mao enquanto carrega e fica no tapete depois de entregar.
        if (!menu) {
            if (currentTask == Logic.TaskType.TOY && !toyTaken && !toyDropped) {
                drawModel("bear", -12.3f, 0.62f, House.TOY_PICKUP.z, 1.2f, 1.35f);
            }
            if (toyDropped) {
                drawModel("bear", House.TOY_DROP.x, 0f, House.TOY_DROP.z, 0.4f, 1.5f);
            }
            if (toyTaken && !toyDropped && toyCarrierId >= 0
                    && toyCarrierId != myId) {
                RemotePlayer carrier = remotes.get(toyCarrierId);
                if (carrier != null && !carrier.hidden) {
                    drawModel("bear", carrier.x, 0.75f, carrier.z,
                            carrier.yaw + 3.14159f, 0.95f);
                }
            }
            if (hasToy && !hidden && state == State.PLAYING) {
                float sinY2 = (float) Math.sin(yaw), cosY2 = (float) Math.cos(yaw);
                float bobToy = (float) Math.sin(bobPhase) * 0.02f;
                drawModel("bear",
                        camX + dirX * 0.55f - cosY2 * 0.30f,
                        eyeY + dirY * 0.55f - 0.48f + bobToy,
                        camZ + dirZ * 0.55f + sinY2 * 0.30f,
                        yaw + 3.14159f, 0.85f);
            }
        }

        Dyn dyn = dynBuf;
        dyn.clear();
        double t = System.currentTimeMillis() / 1000.0;
        if (!menu) buildDynamic(dyn, t, camX, eyeY, camZ, dirX, dirY, dirZ);
        else {
            float turn = menuHeadTurn(t);
            float faceCam = (float) Math.atan2(-(camX - mx), -(camZ - mz));
            float dYaw = faceCam - mYaw;
            while (dYaw > Math.PI) dYaw -= (float) (2 * Math.PI);
            while (dYaw < -Math.PI) dYaw += (float) (2 * Math.PI);
            // Deriva lenta: os olhos vagam no escuro, como se ele
            // estivesse observando o jogador (respiração já balança).
            float driftX = (float) Math.sin(t * 0.21) * 0.10f;
            float driftZ = (float) Math.cos(t * 0.16) * 0.07f;
            addMonster(dyn, t, mx + driftX, mz + driftZ,
                    mYaw + dYaw * turn, 1.18f, false);
        }
        if (dyn.n > 0) {
            if (dynFloatBuffer == null
                    || dynFloatBuffer.capacity() < dyn.n) {
                dynFloatBuffer = ByteBuffer.allocateDirect(
                        Math.max(dyn.n, 60000) * 4)
                        .order(ByteOrder.nativeOrder()).asFloatBuffer();
            }
            dynFloatBuffer.clear();
            dynFloatBuffer.put(dyn.data, 0, dyn.n);
            dynFloatBuffer.position(0);
            drawBuffer(dynFloatBuffer, dyn.n / 10);
        }

        // Nomes dos outros jogadores projetados (HUD desenha).
        if (isMultiplayer() || playMode == PlayMode.TRAIN_MONSTER) {
            StringBuilder labels = new StringBuilder();
            java.util.List<RemotePlayer> all = new ArrayList<>(remotes.values());
            if (playMode == PlayMode.TRAIN_MONSTER) all.add(botSurvivor);
            for (RemotePlayer rp : all) {
                if (rp.captured || rp.escaped || rp.hidden) continue;
                float[] v = {rp.x, 2.05f, rp.z, 1f};
                float[] clip = new float[4];
                Matrix.multiplyMV(clip, 0, mvp, 0, v, 0);
                if (clip[3] <= 0.1f) continue;
                float nx = clip[0] / clip[3], ny = clip[1] / clip[3];
                if (nx < -1 || nx > 1 || ny < -1 || ny > 1) continue;
                if (labels.length() > 0) labels.append(';');
                labels.append((nx * 0.5f + 0.5f)).append(',')
                        .append((0.5f - ny * 0.5f)).append(',')
                        .append(rp.monster ? "👹 " + rp.name : rp.name);
            }
            remoteLabels = labels.toString();
        } else {
            remoteLabels = "";
        }
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aNormal);
        GLES20.glDisableVertexAttribArray(aColor);
    }

    /** Objeto procurado atual {x,y,z} p/ luzinha no próprio objeto
     *  (0.5.0: sem coluna de luz; null = nada procurado). */
    private float[] objectivePoint() {
        if (state != State.PLAYING) return null;
        if (currentTask != null) {
            switch (currentTask) {
                case TOY:
                    if (hasToy) return new float[]{House.TOY_DROP.x, 0.4f, House.TOY_DROP.z};
                    if (!toyDropped) return new float[]{House.TOY_PICKUP.x, 0.9f, House.TOY_PICKUP.z};
                    return null;
                case FUSE:
                    return fuseSpot == null ? null
                            : new float[]{fuseSpot.x, fuseSpot.y, fuseSpot.z};
                case CANDLES: {
                    float[] best = null; float bd = 1e9f;
                    for (int i = 0; i < candleLit.length; i++) {
                        if (!candleLit[i]) continue;
                        float d = dist(px, pz, House.CANDLES[i][0], House.CANDLES[i][1]);
                        if (d < bd) { bd = d; best = House.CANDLES[i]; }
                    }
                    return best == null ? null : new float[]{best[0], 1.1f, best[1]};
                }
                case PAGES: {
                    House.Spot best = null; float bd = 1e9f;
                    for (int i = 0; i < pageActive.length; i++) {
                        if (!pageActive[i] || pageTaken[i]) continue;
                        float d = dist(px, pz, House.PAGE_SPOTS[i].x, House.PAGE_SPOTS[i].z);
                        if (d < bd) { bd = d; best = House.PAGE_SPOTS[i]; }
                    }
                    return best == null ? null : new float[]{best.x, best.y, best.z};
                }
                case WINDOWS: {
                    float[] best = null; float bd = 1e9f;
                    for (int i = 0; i < windowActive.length; i++) {
                        if (!windowActive[i] || windowClosed[i]) continue;
                        float d = dist(px, pz, House.WINDOWS[i][0], House.WINDOWS[i][1]);
                        if (d < bd) { bd = d; best = House.WINDOWS[i]; }
                    }
                    return best == null ? null : new float[]{best[0], 1.8f, best[1]};
                }
                case TV:
                    return tvOn ? new float[]{House.TV_SPOT.x, 1.0f, House.TV_SPOT.z} : null;
                case BREAKER:
                    return new float[]{House.BREAKER_SPOT.x, 1.5f, House.BREAKER_SPOT.z};
                case BATTERY: {
                    House.Spot best = null; float bd = 1e9f;
                    for (int i = 0; i < House.BATTERY_SPOTS.length; i++) {
                        if (batteryTaken[i]) continue;
                        float d = dist(px, pz, House.BATTERY_SPOTS[i].x,
                                House.BATTERY_SPOTS[i].z);
                        if (d < bd) { bd = d; best = House.BATTERY_SPOTS[i]; }
                    }
                    return best == null ? null : new float[]{best.x, best.y, best.z};
                }
                case PHOTOS: {
                    House.Spot best = null; float bd = 1e9f;
                    for (int i = 0; i < photoActive.length; i++) {
                        if (!photoActive[i] || photoTaken[i]) continue;
                        float d = dist(px, pz, House.PHOTO_SPOTS[i].x, House.PHOTO_SPOTS[i].z);
                        if (d < bd) { bd = d; best = House.PHOTO_SPOTS[i]; }
                    }
                    return best == null ? null : new float[]{best.x, best.y, best.z};
                }
                case ALTAR: {
                    float[] best = null; float bd = 1e9f;
                    for (int i = 0; i < altarLit.length; i++) {
                        if (altarLit[i]) continue;
                        float d = dist(px, pz, House.ALTAR_CANDLES[i][0], House.ALTAR_CANDLES[i][1]);
                        if (d < bd) { bd = d; best = House.ALTAR_CANDLES[i]; }
                    }
                    return best == null ? null : new float[]{best[0], 0.5f, best[1]};
                }
                case GATE:
                    return gateDone ? null
                            : new float[]{House.GATE_SPOT.x, 1.1f, House.GATE_SPOT.z};
                case GENERATOR:
                    return generatorDone ? null : new float[]{
                            House.GENERATOR_SPOT.x, 0.9f, House.GENERATOR_SPOT.z};
                case CURTAINS: {
                    float[] best = null; float bd = 1e9f;
                    for (int i = 0; i < curtainActive.length; i++) {
                        if (!curtainActive[i] || curtainClosed[i]) continue;
                        float d = dist(px, pz, House.WINDOWS[i][0], House.WINDOWS[i][1]);
                        if (d < bd) { bd = d; best = House.WINDOWS[i]; }
                    }
                    return best == null ? null : new float[]{best[0], 1.8f, best[1]};
                }
                case DOLL_ALTAR:
                    if (dollDelivered) return null;
                    if (dollCarried) return new float[]{
                            House.ALTAR_SPOT.x, 0.5f, House.ALTAR_SPOT.z};
                    float[] dollPos = House.DOLL_SPOTS[dollSpot % House.DOLL_SPOTS.length];
                    return new float[]{dollPos[0], 0.7f, dollPos[1]};
                case SHED_KEY:
                    if (shedOpened) return null;
                    if (hasShedKey) return new float[]{
                            House.SHED_DOOR_SPOT.x, 1.1f, House.SHED_DOOR_SPOT.z};
                    return new float[]{House.SHED_KEY_SPOT.x, House.SHED_KEY_SPOT.y, House.SHED_KEY_SPOT.z};
                case MIRROR:
                    return new float[]{House.MIRROR_SPOT.x, 1.6f, House.MIRROR_SPOT.z};
                case YARD_PAGES: {
                    House.Spot best = null; float bd = 1e9f;
                    for (int i = 0; i < yardPageActive.length; i++) {
                        if (!yardPageActive[i] || yardPageTaken[i]) continue;
                        float d = dist(px, pz, House.YARD_PAGE_SPOTS[i].x,
                                House.YARD_PAGE_SPOTS[i].z);
                        if (d < bd) { bd = d; best = House.YARD_PAGE_SPOTS[i]; }
                    }
                    return best == null ? null : new float[]{best.x, best.y, best.z};
                }
                case DISTRACT:
                    if (canThrown || carryingCan) return null;
                    House.Spot best = null; float bd = 1e9f;
                    for (int i = 0; i < House.CAN_SPOTS.length; i++) {
                        float d = dist(px, pz, House.CAN_SPOTS[i].x, House.CAN_SPOTS[i].z);
                        if (d < bd) { bd = d; best = House.CAN_SPOTS[i]; }
                    }
                    return best == null ? null : new float[]{best.x, best.y, best.z};
                default:
                    return null; // silencio/sussurro/esconder: sem luzinha
            }
        }
        if (tasksDone >= tasksTotal) {
            if (hasKey) return new float[]{House.EXIT_X, 1.2f, House.EXIT_Z + 0.6f};
            if (keySpot != null) return new float[]{keySpot.x, keySpot.y, keySpot.z};
        }
        if (!hasKey && keySpot != null) {
            return new float[]{keySpot.x, keySpot.y, keySpot.z};
        }
        return null;
    }

    private void drawModel(String name, float x, float y, float z,
                           float rotY, float scale) {
        ModelMesh mesh = models.get(name);
        if (mesh == null) return;
        Matrix.setIdentityM(modelMat, 0);
        Matrix.translateM(modelMat, 0, x, y, z);
        Matrix.rotateM(modelMat, 0, (float) Math.toDegrees(rotY), 0f, 1f, 0f);
        Matrix.scaleM(modelMat, 0, scale, scale, scale);
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMat, 0);
        drawBuffer(mesh.buffer, mesh.verts);
        GLES20.glUniformMatrix4fv(uModel, 1, false, IDENTITY, 0);
    }

    private void buildDynamic(Dyn dyn, double t, float camX, float eyeY,
                              float camZ, float dirX, float dirY, float dirZ) {
        // 0.6.3: itens apoiados na superfície (y do ponto), sem
        // flutuar/girar — brilho discreto só pra achar no escuro.
        if (!hasKey && keySpot != null) {
            addBox(dyn, new House.RBox(keySpot.x, keySpot.y, keySpot.z, 0.30f, 0.07f, 0.09f,
                    0.80f, 0.62f, 0.18f, 0.28f));
            addBox(dyn, new House.RBox(keySpot.x - 0.18f, keySpot.y, keySpot.z, 0.12f, 0.16f, 0.06f,
                    0.80f, 0.62f, 0.18f, 0.28f));
        }
        if (fuseVisible && !fuseTaken && fuseSpot != null) {
            addBox(dyn, new House.RBox(fuseSpot.x, fuseSpot.y, fuseSpot.z, 0.15f, 0.30f, 0.15f,
                    0.20f, 0.60f, 0.70f, 0.28f));
        }
        // Baterias espalhadas pela casa e pelo quintal (brilham de leve).
        for (int i = 0; i < House.BATTERY_SPOTS.length; i++) {
            if (batteryTaken[i]) continue;
            House.Spot bs = House.BATTERY_SPOTS[i];
            if (dist(camX, camZ, bs.x, bs.z) > 15f) continue;
            float rot = i * 0.7f;
            addRotBox(dyn, bs.x, bs.y, bs.z, 0.085f, 0.21f, 0.085f, rot, 0f,
                    0.18f, 0.68f, 0.25f, 0.30f);
            addRotBox(dyn, bs.x, bs.y + 0.13f, bs.z, 0.045f, 0.05f, 0.045f, rot, 0f,
                    0.70f, 0.70f, 0.70f, 0.22f);
            addRotBox(dyn, bs.x, bs.y, bs.z, 0.095f, 0.06f, 0.095f, rot, 0f,
                    0.72f, 0.58f, 0.16f, 0.26f);
        }
        for (int i = 0; i < pageActive.length; i++) {
            if (pageActive[i] && !pageTaken[i]) {
                // Página deitada na superfície, sem girar no ar.
                addRotBox(dyn, House.PAGE_SPOTS[i].x, House.PAGE_SPOTS[i].y,
                        House.PAGE_SPOTS[i].z, 0.34f, 0.03f, 0.46f,
                        i * 0.6f, 0f, 0.66f, 0.62f, 0.50f, 0.16f);
            }
        }
        for (int i = 0; i < candleLit.length; i++) {
            float cx = House.CANDLES[i][0], cz = House.CANDLES[i][1];
            addBox(dyn, new House.RBox(cx, 0.92f, cz, 0.09f, 0.20f, 0.09f,
                    0.85f, 0.82f, 0.72f, 0.05f));
            if (candleLit[i]) {
                float fl = 0.16f + rnd.nextFloat() * 0.05f;
                addBox(dyn, new House.RBox(cx, 1.10f, cz, 0.055f, fl, 0.055f,
                        1f, 0.62f, 0.15f, 1.4f));
            }
        }
        if (tvOn) {
            float glow = 0.55f + rnd.nextFloat() * 0.5f;
            addBox(dyn, new House.RBox(-6.78f, 1.02f, 4.95f, 0.05f, 0.62f, 1.05f,
                    0.75f, 0.85f, 1f, glow));
        }
        for (int i = 0; i < windowClosed.length; i++) {
            if (windowActive[i] && windowClosed[i]) {
                float[] w = House.WINDOWS[i];
                boolean vertical = w[2] != 0f;
                float ix = vertical ? (w[0] > 0 ? -0.13f : 0.13f) : 0f;
                float iz = vertical ? 0f : (w[1] > 0 ? -0.13f : 0.13f);
                addBox(dyn, new House.RBox(w[0] + ix, 1.8f, w[1] + iz,
                        vertical ? 0.05f : 1.7f, 2.0f, vertical ? 1.7f : 0.05f,
                        0.20f, 0.10f, 0.14f, 0f));
            }
        }
        // Fotos / páginas do quintal / latas das tarefas novas.
        for (int i = 0; i < photoActive.length; i++) {
            if (photoActive[i] && !photoTaken[i]) {
                addRotBox(dyn, House.PHOTO_SPOTS[i].x, House.PHOTO_SPOTS[i].y,
                        House.PHOTO_SPOTS[i].z, 0.44f, 0.58f, 0.03f,
                        House.PHOTO_SPOTS[i].rotY, 0.04f,
                        0.48f, 0.42f, 0.34f, 0.12f);
            }
        }
        for (int i = 0; i < yardPageActive.length; i++) {
            if (yardPageActive[i] && !yardPageTaken[i]) {
                addRotBox(dyn, House.YARD_PAGE_SPOTS[i].x,
                        House.YARD_PAGE_SPOTS[i].y,
                        House.YARD_PAGE_SPOTS[i].z, 0.32f, 0.03f, 0.44f,
                        i * 0.8f, 0f, 0.66f, 0.62f, 0.50f, 0.16f);
            }
        }
        if (currentTask == Logic.TaskType.DISTRACT && !carryingCan && !canThrown) {
            for (int i = 0; i < House.CAN_SPOTS.length; i++) {
                if (i == canTakenIndex) continue;
                addRotBox(dyn, House.CAN_SPOTS[i].x, House.CAN_SPOTS[i].y,
                        House.CAN_SPOTS[i].z, 0.09f, 0.16f, 0.09f,
                        i * 0.9f, 0f, 0.58f, 0.60f, 0.64f, 0.20f);
            }
        }
        if (thrownCanT > 0) {
            addRotBox(dyn, thrownCanX, 0.12f, thrownCanZ, 0.09f, 0.16f, 0.09f,
                    (float) (t * 7), 1.2f, 0.75f, 0.78f, 0.82f, 0.3f);
        }
        if (currentTask == Logic.TaskType.SHED_KEY && !hasShedKey && !shedOpened) {
            addBox(dyn, new House.RBox(House.SHED_KEY_SPOT.x,
                    House.SHED_KEY_SPOT.y, House.SHED_KEY_SPOT.z,
                    0.26f, 0.07f, 0.08f, 0.72f, 0.55f, 0.20f, 0.28f));
        }
        // Luz NO objeto procurado (0.5.0): halo pequeno pulsante ao redor
        // dele + luz local no shader (uObjective). Sem coluna atravessando
        // a tela, sem negócio azul no quintal.
        float[] obj = localMonster ? null : objectivePoint();
        float dObj = obj == null ? -1f : dist(camX, camZ, obj[0], obj[2]);
        // 0.6.0: orientação por dificuldade — Fácil setinha sempre +
        // distância + luzinha; Médio setinha de vez em quando (sem
        // distância) + luzinha; Difícil/Pesadelo nada.
        boolean glowOn = obj != null
                && Logic.objectiveGlowVisible(effDiff(), dObj);
        objectiveUniform = glowOn
                ? new float[]{obj[0], obj[1], obj[2],
                        0.55f + 0.45f * (float) Math.sin(t * 3.4)}
                : null;
        if (obj != null) {
            objectiveDist = dObj;
            objectiveBearingDeg = (float) Logic.objectiveBearingDeg(
                    px, pz, yaw, obj[0], obj[2]);
            objectiveArrowVisible = Logic.objectiveArrowVisible(
                    effDiff(), timeSec, dObj);
            objectiveArrowDistance = Logic.objectiveArrowShowsDistance(effDiff());
            float glow = (float) Logic.objectiveGlow(t, dObj);
            if (glowOn) {
                float ringR = 0.34f + 0.07f * (float) Math.sin(t * 3.4);
                for (int i = 0; i < 8; i++) {
                    double ang = t * 1.6 + i * Math.PI / 4;
                    addBox(dyn, new House.RBox(
                            obj[0] + (float) Math.cos(ang) * ringR,
                            obj[1] + (float) Math.sin(t * 2.2 + i) * 0.05f,
                            obj[2] + (float) Math.sin(ang) * ringR,
                            0.045f, 0.045f, 0.045f,
                            1f, 0.82f, 0.35f, 0.55f + glow * 0.9f));
                }
                addBox(dyn, new House.RBox(obj[0], obj[1], obj[2],
                        0.07f, 0.07f, 0.07f, 1f, 0.88f, 0.45f, 0.5f + glow));
            }
        } else {
            objectiveDist = -1f;
            objectiveBearingDeg = Float.NaN;
            objectiveArrowVisible = false;
            objectiveArrowDistance = false;
        }
        // Boneca amaldiçoada: muda de lugar a cada trovoada.
        float[] doll = dollDelivered
                ? new float[]{House.ALTAR_SPOT.x, House.ALTAR_SPOT.z}
                : House.DOLL_SPOTS[dollSpot % House.DOLL_SPOTS.length];
        if (!dollCarried && dollCarrierId < 0
                && dist(camX, camZ, doll[0], doll[1]) < 14f) {
            float dollYaw = (float) Math.atan2(-(camX - doll[0]), -(camZ - doll[1]));
            addRotBox(dyn, doll[0], 0.30f, doll[1], 0.26f, 0.6f, 0.2f,
                    dollYaw, 0.1f, 0.42f, 0.36f, 0.38f, 0.05f);
            addRotBox(dyn, doll[0], 0.74f, doll[1], 0.24f, 0.28f, 0.22f,
                    dollYaw, 0.22f, 0.72f, 0.66f, 0.58f, 0.06f);
            float dfx = (float) -Math.sin(dollYaw), dfz = (float) -Math.cos(dollYaw);
            addBox(dyn, new House.RBox(doll[0] + dfx * 0.13f, 0.78f,
                    doll[1] + dfz * 0.13f, 0.16f, 0.05f, 0.05f,
                    0.02f, 0.01f, 0.01f, 0.1f));
        }
        // Velas negras dos altares (chama azul tremulando). Na tarefa do
        // altar, as da biblioteca começam apagadas e acendem uma a uma.
        for (float[] altar : new float[][]{{1.15f, 1.9f}, {-10.1f, 17.7f}}) {
            for (int i = -1; i <= 1; i++) {
                float cx = altar[0] + i * 0.34f, cz = altar[1] + (i == 0 ? 0.28f : -0.1f);
                float baseY = altar[1] > 10f ? 0.62f : 0.12f;
                addBox(dyn, new House.RBox(cx, baseY, cz, 0.07f, 0.24f, 0.07f,
                        0.05f, 0.05f, 0.06f, 0.02f));
                boolean flameOn = altar[1] > 10f
                        || currentTask != Logic.TaskType.ALTAR || altarLit[i + 1];
                if (flameOn) {
                    float fl = 0.13f + rnd.nextFloat() * 0.05f;
                    addBox(dyn, new House.RBox(cx, baseY + 0.19f, cz, 0.045f, fl, 0.045f,
                            0.35f, 0.55f, 1f, 1.3f));
                }
            }
        }
        // Figura no espelho do banheiro (so as vezes, sem matar).
        if (pz < -3.35f && px > -6.5f && px < 0f && Math.cos(yaw) > 0.55f
                && ((long) (t / 9) % 3 == 0)) {
            addBox(dyn, new House.RBox(-3.6f, 1.62f, -9.78f, 0.34f, 0.62f, 0.04f,
                    0.03f, 0.03f, 0.04f, 0.12f));
            addBox(dyn, new House.RBox(-3.68f, 1.72f, -9.75f, 0.05f, 0.05f, 0.03f,
                    1f, 0.12f, 0.08f, 1.5f));
            addBox(dyn, new House.RBox(-3.52f, 1.72f, -9.75f, 0.05f, 0.05f, 0.03f,
                    1f, 0.12f, 0.08f, 1.5f));
        }
        // Roupa no varal balancando com o vento do quintal.
        for (int i = 0; i < 3; i++) {
            float cx = -7.9f + i * 1.35f;
            float sway = (float) Math.sin(t * 1.7 + i * 2.1) * 0.16f;
            addRotBox(dyn, cx, 1.62f, 13.4f, 0.85f, 0.85f, 0.04f,
                    sway, sway * 0.7f,
                    0.32f - i * 0.05f, 0.30f, 0.34f - i * 0.04f, 0.02f);
        }
        // Ceu do quintal: lua e estrelas (longe, emissivas).
        if (pz > 6f) {
            addBox(dyn, new House.RBox(-9f, 17f, 38f, 3.2f, 3.2f, 0.3f,
                    0.85f, 0.88f, 0.95f, 1.15f));
            for (int i = 0; i < 42; i++) {
                float sx = -24f + (i * 37 % 48);
                float sy = 9f + (i * 23 % 14);
                float tw = 0.45f + 0.4f * (float) Math.sin(t * 2 + i * 1.7);
                addBox(dyn, new House.RBox(sx, sy, 40f, 0.14f, 0.14f, 0.1f,
                        0.8f, 0.85f, 1f, tw));
            }
            // Chuva no quintal: riscos caindo ao redor da camera.
            int drops = qualityLevel == 0 ? 0 : qualityLevel == 1 ? 36 : 72;
            for (int i = 0; i < drops; i++) {
                float rx = camX + ((i * 37 % 90) / 10f - 4.5f);
                float rz = camZ + ((i * 53 % 90) / 10f - 4.5f);
                if (rz < House.MAX_Z) continue;
                float ry = 3.4f - (float) ((t * 6.5 + i * 0.37) % 3.4);
                addRotBox(dyn, rx, ry, rz, 0.012f, 0.34f, 0.012f,
                        0f, 0.14f, 0.55f, 0.65f, 0.85f, 0.30f);
            }
        }
        // Portas dos fundos rangendo devagar com o vento (so visual).
        for (float doorX : new float[]{-3.25f, 9.75f}) {
            if (dist(camX, camZ, doorX, House.MAX_Z) > 13f) continue;
            float ang = 0.38f + (float) Math.sin(t * 0.55 + doorX) * 0.20f;
            float hingeX = doorX - 0.68f;
            float pcx = hingeX + (float) Math.cos(ang) * 0.34f;
            float pcz = House.MAX_Z - (float) Math.sin(ang) * 0.34f;
            addRotBox(dyn, pcx, 1.05f, pcz, 0.68f, 2.1f, 0.05f,
                    ang, 0f, 0.30f, 0.22f, 0.16f, 0.02f);
            addRotBox(dyn, pcx + (float) Math.cos(ang) * 0.26f, 1.02f,
                    pcz - (float) Math.sin(ang) * 0.26f,
                    0.06f, 0.06f, 0.10f, ang, 0f, 0.55f, 0.48f, 0.30f, 0.08f);
        }
        if (timeSec < ghostUntil && !localMonster) {
            addMonster(dyn, t, ghostX, ghostZ, ghostYaw, 1f, true);
        }
        if (timeSec < spiritUntil && !localMonster) {
            addSpirit(dyn, t, spiritX, spiritZ, spiritYaw);
        }
        if (timeSec < fakeMonsterUntil && !localMonster) {
            addMonster(dyn, t, fakeMonsterX, fakeMonsterZ, fakeMonsterYaw,
                    1.05f, true);
        }
        // Monstro: IA (single), bot cego (treino) ou outro jogador (LAN).
        // Jogando DE monstro, não desenha o próprio corpo.
        if (!localMonster) {
            addMonster(dyn, t, mx, mz, mYaw, state == State.CAUGHT ? 1.12f : 1f, false);
        }
        // Outros sobreviventes (LAN) e bot do treino.
        if (isMultiplayer()) {
            for (RemotePlayer rp : remotes.values()) {
                if (rp.monster || rp.captured || rp.escaped || rp.hidden) continue;
                if (dist(camX, camZ, rp.x, rp.z) > 20f) continue;
                addSurvivor(dyn, t, rp);
            }
        }
        if (playMode == PlayMode.TRAIN_MONSTER
                && !botSurvivor.captured && !botSurvivor.escaped
                && !botSurvivor.hidden) {
            addSurvivor(dyn, t, botSurvivor);
        }
        // Lanterna na mao, canto inferior direito da visao.
        if (!hidden && !localMonster && !spectator && state == State.PLAYING) {
            float sinY = (float) Math.sin(yaw), cosY = (float) Math.cos(yaw);
            float rx = cosY, rz = -sinY;
            float handSway = (float) Math.sin(bobPhase) * 0.022f
                    * (reduceBob ? 0.3f : 1f);
            float bx = camX + dirX * 0.58f + rx * (0.27f + handSway);
            float by = eyeY + dirY * 0.58f - 0.27f
                    + (float) Math.cos(bobPhase * 2) * 0.012f;
            float bz = camZ + dirZ * 0.58f + rz * (0.27f + handSway);
            addRotBox(dyn, bx, by, bz, 0.065f, 0.065f, 0.26f, yaw, 0f,
                    0.10f, 0.10f, 0.11f, 0.02f);
            addRotBox(dyn, bx + dirX * 0.15f, by + dirY * 0.15f, bz + dirZ * 0.15f,
                    0.095f, 0.095f, 0.09f, yaw, 0f, 0.16f, 0.16f, 0.17f, 0.03f);
            addRotBox(dyn, bx + dirX * 0.20f, by + dirY * 0.20f, bz + dirZ * 0.20f,
                    0.07f, 0.07f, 0.02f, yaw, 0f,
                    flashlightOn ? 1f : 0.25f, flashlightOn ? 0.92f : 0.25f,
                    flashlightOn ? 0.65f : 0.28f, flashlightOn ? 1.6f : 0.05f);
            addRotBox(dyn, bx - dirX * 0.04f, by - 0.07f, bz - dirZ * 0.04f,
                    0.085f, 0.07f, 0.16f, yaw, 0f, 0.55f, 0.42f, 0.32f, 0.02f);
        }
    }

    /** Caixa rotacionada (yaw + inclinação lateral). */
    private static void addRotBox(Dyn out, float cx, float cy, float cz,
                                  float sx, float sy, float sz, float rotY, float rotZ,
                                  float r, float g, float b, float emissive) {
        float[][] corners = new float[8][3];
        int i = 0;
        for (int xi = -1; xi <= 1; xi += 2)
            for (int yi = -1; yi <= 1; yi += 2)
                for (int zi = -1; zi <= 1; zi += 2) {
                    float x = xi * sx / 2, y = yi * sy / 2, z = zi * sz / 2;
                    float czr = (float) Math.cos(rotZ), szr = (float) Math.sin(rotZ);
                    float x1 = x * czr - y * szr, y1 = x * szr + y * czr;
                    float cyr = (float) Math.cos(rotY), syr = (float) Math.sin(rotY);
                    corners[i][0] = cx + x1 * cyr + z * syr;
                    corners[i][1] = cy + y1;
                    corners[i][2] = cz - x1 * syr + z * cyr;
                    i++;
                }
        int[][] quads = {
            {1, 5, 7, 3}, {4, 0, 2, 6}, {3, 7, 6, 2},
            {0, 4, 5, 1}, {5, 4, 6, 7}, {0, 1, 3, 2},
        };
        for (int[] q : quads) {
            int[] tri = {q[0], q[1], q[2], q[0], q[2], q[3]};
            float[] a = corners[q[0]], bq = corners[q[1]], cq = corners[q[2]];
            float ux = bq[0] - a[0], uy = bq[1] - a[1], uz = bq[2] - a[2];
            float vx = cq[0] - a[0], vy = cq[1] - a[1], vz = cq[2] - a[2];
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float ln = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (ln < 1e-6f) ln = 1f;
            for (int idx : tri) {
                out.add(corners[idx][0]); out.add(corners[idx][1]); out.add(corners[idx][2]);
                out.add(nx / ln); out.add(ny / ln); out.add(nz / ln);
                out.add(r); out.add(g); out.add(b); out.add(emissive);
            }
        }
    }

    /** Sobrevivente animado (outro jogador ou bot): corpo, braços, pernas,
     *  lanterna na mão. No sonar do monstro cego brilha vermelho. */
    private void addSurvivor(Dyn dyn, double t, RemotePlayer rp) {
        boolean sonarOn = blindMode() && sonarReveal() > 0;
        float em = sonarOn ? 1.6f : 0.03f;
        float r = sonarOn ? 1f : 0.30f, g = sonarOn ? 0.15f : 0.34f,
                b = sonarOn ? 0.10f : 0.52f;
        float sin = (float) Math.sin(rp.yaw), cos = (float) Math.cos(rp.yaw);
        float rx = cos, rz = -sin;
        float fx = -sin, fz = -cos;
        float crouchY = rp.crouched ? -0.42f : 0f;
        float bob = rp.moving ? (float) Math.abs(Math.sin(rp.phase)) * 0.05f : 0f;
        float swing = rp.moving ? (float) Math.sin(rp.phase) * 0.5f : 0f;
        addBox(dyn, new House.RBox(rp.x, 0.015f, rp.z, 0.7f, 0.03f, 0.7f,
                0.01f, 0.01f, 0.015f, 0f));
        // pernas alternando
        for (int side = -1; side <= 1; side += 2) {
            float legSwing = swing * side;
            addRotBox(dyn, rp.x + rx * 0.14f * side + fx * legSwing * 0.3f,
                    0.42f + crouchY * 0.5f, rp.z + rz * 0.14f * side + fz * legSwing * 0.3f,
                    0.16f, 0.84f, 0.16f, rp.yaw, legSwing * 0.4f,
                    0.16f, 0.17f, 0.24f, em * 0.6f);
        }
        // tronco + cabeça
        addRotBox(dyn, rp.x, 1.12f + crouchY + bob, rp.z, 0.46f, 0.62f, 0.28f,
                rp.yaw, 0f, r, g, b, em);
        addRotBox(dyn, rp.x, 1.62f + crouchY + bob, rp.z, 0.30f, 0.36f, 0.30f,
                rp.yaw, 0f, 0.72f, 0.58f, 0.46f, em);
        addRotBox(dyn, rp.x - fx * 0.05f, 1.82f + crouchY + bob, rp.z - fz * 0.05f,
                0.34f, 0.14f, 0.34f, rp.yaw, 0f, 0.10f, 0.08f, 0.07f, em * 0.5f);
        // braços: um segura a lanterna pra frente
        for (int side = -1; side <= 1; side += 2) {
            float armSwing = side > 0 ? 0.9f : -swing;
            addRotBox(dyn, rp.x + rx * 0.32f * side + fx * (side > 0 ? 0.22f : 0f),
                    1.18f + crouchY + bob, rp.z + rz * 0.32f * side
                            + fz * (side > 0 ? 0.22f : 0f),
                    0.13f, 0.58f, 0.13f, rp.yaw, armSwing * 0.55f * side,
                    r * 0.85f, g * 0.85f, b * 0.85f, em);
        }
        if (rp.flashlight) {
            addBox(dyn, new House.RBox(rp.x + fx * 0.48f + rx * 0.32f,
                    1.05f + crouchY + bob, rp.z + fz * 0.48f + rz * 0.32f,
                    0.09f, 0.09f, 0.09f, 1f, 0.92f, 0.65f, 1.7f));
        }
    }

    /** Entidade original: sombra alta de manto, capuz, braços longos com dedos. */
    private void addMonster(Dyn dyn, double t, float x, float z,
                            float faceYaw, float scale, boolean ghost) {
        boolean chase0 = monsterMode == MonsterMode.CHASE || state == State.CAUGHT;
        // 0.6.2: "andando" é velocidade real; bloqueado ele agarra/
        // fareja com animação no tempo, sem pose congelada.
        boolean moving = monsterMoving || state == State.CAUGHT;
        float bobM = (float) Logic.monsterBob(monsterAnimPhase, moving) * scale;
        float sway = (float) (Math.sin(t * 1.7) * 0.05f
                + Math.sin(monsterAnimPhase) * (moving ? 0.07f : 0f)) * scale;
        float breathe = (float) Math.sin(t * 2.3) * 0.02f * scale + bobM;
        float dark = ghost ? 0.015f : 0.04f;
        float sin = (float) Math.sin(faceYaw), cos = (float) Math.cos(faceYaw);
        float rx = cos, rz = -sin;
        float fx = -sin, fz = -cos;
        addBox(dyn, new House.RBox(x, 0.015f, z, 1.15f * scale, 0.03f, 1.15f * scale,
                0.01f, 0.01f, 0.015f, 0f));
        addRotBox(dyn, x + sway * 0.4f, 0.42f * scale, z, 0.92f * scale, 0.85f * scale,
                0.62f * scale, faceYaw, sway * 0.5f, dark, dark, dark + 0.025f, 0f);
        addRotBox(dyn, x + sway * 0.7f, 1.18f * scale, z, 0.66f * scale, 0.85f * scale,
                0.46f * scale, faceYaw, sway * 0.8f, dark + 0.008f, dark + 0.008f, dark + 0.03f, 0f);
        addRotBox(dyn, x + sway, (1.78f + breathe) * scale, z, 0.84f * scale, 0.5f * scale,
                0.5f * scale, faceYaw, sway, dark + 0.015f, dark + 0.015f, dark + 0.035f, 0f);
        boolean chase = chase0;
        float armY = (chase ? 1.72f : 1.28f) * scale + bobM;
        for (int side = -1; side <= 1; side += 2) {
            float armTilt = (float) Logic.monsterArmTilt(chase,
                    monsterMode == MonsterMode.INVESTIGATE, moving,
                    monsterAnimPhase, t, side);
            float reach = chase ? 0.30f * scale : 0f;
            float ax = x + rx * 0.48f * scale * side + sway + fx * reach;
            float az = z + rz * 0.48f * scale * side + fz * reach;
            addRotBox(dyn, ax, armY, az, 0.15f * scale, 1.55f * scale, 0.15f * scale,
                    faceYaw, armTilt * side, dark + 0.012f, dark + 0.012f, dark + 0.03f, 0f);
            float hx = ax + rx * (float) Math.sin(armTilt) * 0.78f * scale * side;
            float hy = armY - (float) Math.cos(armTilt) * 0.82f * scale;
            float hz = az + rz * (float) Math.sin(armTilt) * 0.78f * scale * side;
            addRotBox(dyn, hx, hy, hz, 0.13f * scale, 0.22f * scale, 0.13f * scale,
                    faceYaw, armTilt * side, 0.62f, 0.58f, 0.5f, ghost ? 0f : 0.04f);
            for (int f = -1; f <= 1; f++) {
                addRotBox(dyn, hx + rx * 0.05f * scale * f, hy - 0.22f * scale,
                        hz + rz * 0.05f * scale * f,
                        0.035f * scale,
                        (0.3f + (float) Math.sin(t * 6 + f * 2.1 + side) * 0.05f) * scale,
                        0.035f * scale,
                        faceYaw, (armTilt + 0.15f
                                + (float) Math.sin(t * 5 + f) * 0.08f) * side,
                        0.58f, 0.54f, 0.46f, ghost ? 0f : 0.03f);
            }
        }
        boolean investigating = monsterMode == MonsterMode.INVESTIGATE && !ghost;
        float headTilt = (float) Logic.monsterHeadTilt(t, investigating);
        float headScan = investigating ? (float) Math.sin(t * 1.4) * 0.30f : 0f;
        float lunge = state == State.CAUGHT ? 0.35f * scale : 0f;
        float hx = x + sway * 1.7f + rx * headScan * scale + fx * lunge;
        float hz = z + rz * headScan * scale + fz * lunge;
        addRotBox(dyn, hx - fx * 0.07f * scale, (2.42f + breathe) * scale, hz - fz * 0.07f * scale,
                0.5f * scale, 0.66f * scale, 0.5f * scale, faceYaw, 0.16f + headTilt,
                dark + 0.01f, dark + 0.01f, dark + 0.03f, 0f);
        addRotBox(dyn, hx + fx * 0.08f * scale, (2.38f + breathe) * scale, hz + fz * 0.08f * scale,
                0.32f * scale, 0.5f * scale, 0.3f * scale, faceYaw, 0.22f + headTilt,
                ghost ? 0.3f : 0.74f, ghost ? 0.3f : 0.69f, ghost ? 0.3f : 0.6f,
                ghost ? 0f : 0.07f);
        float eyeY = (2.47f + breathe) * scale;
        for (int side = -1; side <= 1; side += 2) {
            addBox(dyn, new House.RBox(
                    hx + fx * 0.24f * scale + rx * 0.09f * scale * side, eyeY,
                    hz + fz * 0.24f * scale + rz * 0.09f * scale * side,
                    0.06f * scale, 0.06f * scale, 0.06f * scale,
                    1f, 0.1f, 0.06f, 1.8f));
        }
        addRotBox(dyn, hx + fx * 0.23f * scale, (2.24f + breathe) * scale,
                hz + fz * 0.23f * scale,
                0.14f * scale, 0.2f * scale, 0.05f * scale, faceYaw, 0.22f,
                0.015f, 0.008f, 0.008f, 0f);
    }
}
