package com.davi.naofacabarulho;

import java.util.ArrayList;
import java.util.List;

/**
 * Casa abandonada grande (0.4.0): grade 4x3 de cômodos + quintal
 * noturno ao sul (nós 12-15), portas em
 * todas as divisórias (voltas/loops para fugir), corredor central,
 * quarto da criança com mini parquinho, esconderijos e luminárias.
 * Modelos 3D reais CC0 (Kenney + Mint, ver CRÉDITOS.md) + geometria
 * procedural para paredes/detalhes. Colisao AABB e grafo de patrulha.
 *
 * Colunas x: [-13,-6.5] [-6.5,0] [0,6.5] [6.5,13]
 * Linhas  z: [-10,-3.35] norte, [-3.35,3.35] meio, [3.35,10] sul
 * Indices: linha*4+coluna.
 *  0 quarto do fundo | 1 banheiro      | 2 despensa   | 3 quarto da saída
 *  4 parquinho       | 5 corredor      | 6 biblioteca | 7 escritório
 *  8 sala de estar   | 9 cozinha       |10 sala jantar|11 área de serviço
 */
public final class House {
    private House() {}

    public static final float MIN_X = -13f, MAX_X = 13f, MIN_Z = -10f, MAX_Z = 10f;
    /** Quintal ao ar livre ao sul da casa (z de 10 até YARD_MAX_Z). */
    public static final float YARD_MAX_Z = 19f;
    public static final float WALL_H = 3.1f;
    public static final float EXIT_X = 9.75f, EXIT_Z = -9.8f;
    public static final float SPAWN_X = -9.75f, SPAWN_Z = 8.7f;
    public static final float MONSTER_X = 3.25f, MONSTER_Z = -6.7f;

    /** Caixa renderizavel: centro, tamanho, cor, emissivo, rotacao Y/Z. */
    public static final class RBox {
        public final float cx, cy, cz, sx, sy, sz, r, g, b, emissive, rotY, rotZ;
        public RBox(float cx, float cy, float cz, float sx, float sy, float sz,
                    float r, float g, float b, float emissive) {
            this(cx, cy, cz, sx, sy, sz, r, g, b, emissive, 0f, 0f);
        }
        public RBox(float cx, float cy, float cz, float sx, float sy, float sz,
                    float r, float g, float b, float emissive, float rotY, float rotZ) {
            this.cx = cx; this.cy = cy; this.cz = cz;
            this.sx = sx; this.sy = sy; this.sz = sz;
            this.r = r; this.g = g; this.b = b; this.emissive = emissive;
            this.rotY = rotY; this.rotZ = rotZ;
        }
    }

    /** Modelo 3D CC0 posicionado. detail=true some na qualidade Leve de longe. */
    public static final class ModelPlace {
        public final String model;
        public final float x, y, z, rotY, scale;
        public final boolean detail;
        public ModelPlace(String model, float x, float y, float z, float rotY,
                          float scale, boolean detail) {
            this.model = model; this.x = x; this.y = y; this.z = z;
            this.rotY = rotY; this.scale = scale; this.detail = detail;
        }
    }
    public static final List<ModelPlace> PLACEMENTS = new ArrayList<>();

    /**
     * Ponto de interagível ancorado (0.6.3): y é a altura do centro do
     * desenho sobre a superfície (móvel/chão/parede) e rotY a orientação
     * da parede quando ele fica pendurado. Nada flutua girando no ar.
     */
    public static final class Spot {
        public final float x, y, z, rotY; public final String room;
        public Spot(float x, float z, String room) { this(x, 0.9f, z, 0f, room); }
        public Spot(float x, float y, float z, String room) { this(x, y, z, 0f, room); }
        public Spot(float x, float y, float z, float rotY, String room) {
            this.x = x; this.y = y; this.z = z; this.rotY = rotY; this.room = room;
        }
    }

    /** Esconderijo: posição escondido + posição ao sair. */
    public static final class HideSpot {
        public final float x, z, exitX, exitZ;
        public final String name;
        public HideSpot(float x, float z, float exitX, float exitZ, String name) {
            this.x = x; this.z = z; this.exitX = exitX; this.exitZ = exitZ; this.name = name;
        }
    }

    public static final List<Logic.Box> COLLISION = new ArrayList<>();
    /** Só paredes/porta: bloqueiam a visao do monstro (móvel baixo, não). */
    public static final List<Logic.Box> LOS_BLOCKERS = new ArrayList<>();
    public static final List<RBox> STATIC = new ArrayList<>();
    public static final float[][] NODES = new float[16][2];
    public static final List<int[]> EDGES = new ArrayList<>();
    public static final String[] ROOM_NAMES = {
        "quarto do fundo", "banheiro", "despensa", "quarto da saída",
        "quarto da criança", "corredor", "biblioteca", "escritório",
        "sala de estar", "cozinha", "sala de jantar", "área de serviço",
        "quintal", "quintal", "quintal", "galpão do quintal",
    };

    public static final Spot[] KEY_SPOTS = {
        new Spot(-12.3f, 0.82f, -6.9f, "quarto do fundo"),   // criado-mudo
        new Spot(-4.6f, 1.02f, 9.15f, "cozinha"),            // bancada
        new Spot(3.25f, 0.88f, 7.3f, "sala de jantar"),      // mesa
        new Spot(4.9f, 0.86f, -1.15f, "biblioteca"),         // escrivaninha
        new Spot(-11.7f, 0.18f, 1.7f, "quarto da criança"),  // tapete
        new Spot(2.5f, 0.55f, -9.15f, "despensa"),           // prateleira baixa
        new Spot(10.4f, 0.62f, 16.9f, "galpão do quintal"),  // bancada
        new Spot(-11.4f, 0.14f, 13.2f, "quintal"),           // grama
    };
    public static final Spot[] FUSE_SPOTS = {
        new Spot(-11.2f, 0.62f, 9.15f, "sala de estar"),  // aparador
        new Spot(8.3f, 0.88f, -2.85f, "escritório"),      // mesa
        new Spot(9.3f, 0.95f, 9.0f, "área de serviço"),   // lavadora
        new Spot(-4.6f, 0.62f, 2.85f, "corredor"),        // aparador
        new Spot(-6.2f, 0.14f, 17.6f, "quintal"),         // grama
    };
    /** Baterias da lanterna espalhadas pela casa e pelo quintal (0.4.0):
     *  pegar recarrega; todas voltam quando a tarefa de pilha começa. */
    public static final Spot[] BATTERY_SPOTS = {
        new Spot(-4.2f, 1.02f, 8.25f, "cozinha"),          // balcão
        new Spot(1.1f, 0.14f, 2.6f, "biblioteca"),         // chão, canto do altar
        new Spot(-3.6f, 0.92f, -9.15f, "banheiro"),        // pia
        new Spot(-11.55f, 0.68f, -2.6f, "quarto da criança"), // beliche
        new Spot(-11.15f, 0.55f, 6.7f, "sala de estar"),   // mesa de centro
        new Spot(-1.35f, 0.92f, 2.75f, "corredor"),        // caixa
        new Spot(8.3f, 0.88f, -2.85f, "escritório"),       // mesa
        new Spot(12.3f, 1.18f, 8.9f, "área de serviço"),   // caixa grande
        new Spot(-8.2f, 0.14f, 12.6f, "quintal"),          // grama
        new Spot(11.9f, 1.02f, 13.6f, "galpão do quintal"),// caixa do galpão
        new Spot(0.4f, 0.14f, 17.9f, "quintal"),           // grama
        new Spot(-12.45f, 0.82f, -6.55f, "quarto do fundo"),// criado-mudo
    };
    public static final Spot[] PAGE_SPOTS = {
        new Spot(-12.35f, 0.68f, 4.35f, "sala de estar"), // braço do sofá
        new Spot(-5.85f, 0.55f, 2.55f, "corredor"),       // poltrona
        new Spot(5.85f, 0.55f, 2.65f, "biblioteca"),      // poltrona
        new Spot(-0.75f, 1.02f, 8.85f, "cozinha"),        // bancada
        new Spot(-7.15f, 0.14f, -4.05f, "quarto do fundo"),// chão
        new Spot(6.0f, 0.92f, 9.3f, "sala de jantar"),    // aparador
    };
    /**
     * Velas acesas da tarefa. Posicoes alcancaveis a pe, longe de colisao
     * de cama/móvel grande (bug da 0.2.0: vela dentro da colisao da cama).
     */
    public static final float[][] CANDLES = {
        {-12.45f, -6.9f}, {5.6f, 9.3f}, {-1.05f, -2.7f}, {5.95f, 1.1f},
    };
    /** Bilhetes: x, z, vertical? (1 = parede vertical, papel de lado).
     *  Todos encostados em parede real, fora de vão de porta (0.6.3:
     *  o do galpão ficava flutuando no vão da abertura). */
    public static final float[][] NOTES = {
        {-9.0f, 9.78f, 0}, {-4.9f, -3.13f, 0}, {-6.72f, -1.8f, 1},
        {-6.28f, 5.2f, 1}, {1.8f, -3.57f, 0}, {6.72f, -5.0f, 1},
        {-5.2f, 10.22f, 0}, {9.2f, 12.90f, 0},
    };
    /** Janelas que a tarefa pode mandar fechar: x, z, rotY da parede. */
    public static final float[][] WINDOWS = {
        {-9.75f, 9.82f, 0f}, {-9.75f, -9.82f, 0f}, {-3.25f, -9.82f, 0f},
        {-12.82f, -2.2f, 1.57f}, {3.25f, 9.82f, 0f}, {12.82f, 6.7f, 1.57f},
    };
    public static final Spot TV_SPOT = new Spot(-7.3f, 4.95f, "sala de estar");
    public static final Spot BREAKER_SPOT = new Spot(6.15f, -6.7f, "despensa");
    public static final Spot TOY_PICKUP = new Spot(-12.2f, 5.95f, "sala de estar");
    public static final Spot TOY_DROP = new Spot(-9.75f, 0.35f, "quarto da criança");

    // ---- pontos das tarefas novas da 0.5.0 (todos alcançáveis a pé) ----
    public static final Spot[] PHOTO_SPOTS = {
        new Spot(-12.78f, 1.72f, 8.2f, 1.57f, "sala de estar"), // parede oeste
        new Spot(6.28f, 1.72f, -2.55f, 1.57f, "biblioteca"),    // parede leste
        new Spot(12.78f, 1.72f, 2.55f, 1.57f, "escritório"),    // parede leste
        new Spot(-2.35f, 1.72f, -9.78f, 0f, "banheiro"),        // parede norte
        new Spot(6.28f, 1.72f, 5.2f, 1.57f, "sala de jantar"),  // parede leste
    };
    /** Velas negras do altar da biblioteca (acender as 3). */
    public static final float[][] ALTAR_CANDLES = {
        {0.81f, 1.8f}, {1.15f, 2.18f}, {1.49f, 1.8f},
    };
    public static final Spot ALTAR_SPOT = new Spot(1.15f, 1.9f, "biblioteca");
    public static final Spot GATE_SPOT = new Spot(0f, 18.45f, "portão do quintal");
    public static final Spot GENERATOR_SPOT = new Spot(10.15f, 17.1f, "galpão do quintal");
    public static final Spot SHED_KEY_SPOT = new Spot(-6.2f, 0.14f, 12.15f, "quintal");
    public static final Spot SHED_DOOR_SPOT = new Spot(8.1f, 15.2f, "galpão do quintal");
    public static final Spot MIRROR_SPOT = new Spot(-3.6f, -9.3f, "banheiro");
    public static final Spot[] YARD_PAGE_SPOTS = {
        new Spot(-11.0f, 0.05f, 14.8f, "quintal"),
        new Spot(0.5f, 0.05f, 16.5f, "quintal"),
        new Spot(5.8f, 0.05f, 11.4f, "quintal"),
        new Spot(-7.0f, 0.05f, 18.15f, "quintal"),
    };
    public static final Spot[] CAN_SPOTS = {
        new Spot(-3.25f, 0.10f, 5.55f, "cozinha"),
        new Spot(2.0f, 0.10f, 14.6f, "quintal"),
        new Spot(-3.25f, 0.10f, 1.75f, "corredor"),
    };
    /** Onde a boneca amaldiçoada pode estar (muda a cada trovoada). */
    public static final float[][] DOLL_SPOTS = {
        {-9.75f, 0.35f}, {1.15f, 1.9f}, {-10.1f, 17.7f}, {-3.25f, -7.0f},
    };

    public static final HideSpot[] HIDE_SPOTS = {
        new HideSpot(-6.95f, -8.8f, -7.95f, -8.8f, "guarda-roupa do quarto do fundo"),
        new HideSpot(12.25f, -6.2f, 10.55f, -6.2f, "embaixo da cama"),
        new HideSpot(-0.75f, -9.3f, -0.75f, -8.05f, "atras da cortina do box"),
        new HideSpot(12.3f, 8.9f, 11.15f, 8.7f, "caixa grande da área de serviço"),
        new HideSpot(-12.6f, 0.2f, -11.65f, 0.2f, "guarda-roupa do quarto da criança"),
        new HideSpot(12.55f, -1.9f, 11.6f, -1.9f, "armario do escritório"),
        new HideSpot(11.9f, 16.9f, 10.9f, 16.2f, "galpão do quintal"),
        new HideSpot(-11.5f, 11.55f, -11.5f, 12.75f, "casinha de cachorro"),
    };

    /** Luminárias de teto com luz de verdade no shader: x, z, modo
     *  (1 = fraca acesa, 2 = piscando/quebrada). */
    public static final float[][] CEILING_LIGHTS = {
        {-9.75f, 6.7f, 2}, {-3.25f, 6.7f, 1}, {-9.75f, 0f, 1},
        {-3.25f, 0f, 2}, {-3.25f, -6.7f, 2}, {9.75f, -6.7f, 1},
    };

    static {
        buildNodes();
        buildWalls();
        buildFloors();
        buildCeiling();
        buildFurniture();
        buildDetails();
        buildYard();
        buildCursed();
    }

    private static void buildNodes() {
        float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
        float[] rows = {-6.7f, 0f, 6.7f};
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 4; c++) {
                NODES[r * 4 + c][0] = cols[c];
                NODES[r * 4 + c][1] = rows[r];
            }
        // Pontos de patrulha em area livre (longe da mesa/ilhas).
        NODES[9][1] = 5.9f;    // cozinha, norte da ilha
        NODES[10][1] = 5.55f;  // jantar, norte da mesa
        NODES[4][1] = 0.35f;   // parquinho, no tapete
        NODES[6][1] = 0.4f;    // biblioteca
        NODES[7][1] = 0.2f;    // escritorio
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 3; c++)
                EDGES.add(new int[]{r * 4 + c, r * 4 + c + 1});
        for (int r = 0; r < 2; r++)
            for (int c = 0; c < 4; c++)
                EDGES.add(new int[]{r * 4 + c, (r + 1) * 4 + c});
        // Quintal noturno (nós 12-15), ligado às portas dos fundos.
        NODES[12][0] = -9.75f; NODES[12][1] = 14.6f;
        NODES[13][0] = -3.25f; NODES[13][1] = 14.6f;
        NODES[14][0] = 3.25f;  NODES[14][1] = 14.6f;
        NODES[15][0] = 9.75f;  NODES[15][1] = 14.6f;
        EDGES.add(new int[]{12, 13});
        EDGES.add(new int[]{13, 14});
        EDGES.add(new int[]{14, 15});
        EDGES.add(new int[]{9, 13});   // porta dos fundos da cozinha
        EDGES.add(new int[]{11, 14});  // porta dos fundos da área de serviço -> quintal
        // Quintal so pelas duas portas dos fundos (sem atalho pela sala).
    }

    // ---------- paredes ----------
    private static void wallV(float x, float z1, float z2) {
        float cz = (z1 + z2) / 2f, len = Math.abs(z2 - z1);
        if (len < 0.05f) return;
        Logic.Box box = new Logic.Box(x - 0.15f, x + 0.15f, z1, z2);
        COLLISION.add(box); LOS_BLOCKERS.add(box);
        STATIC.add(new RBox(x, WALL_H / 2f, cz, 0.3f, WALL_H, len, 0.40f, 0.36f, 0.31f, 0f));
        STATIC.add(new RBox(x, 0.42f, cz, 0.37f, 0.84f, len, 0.21f, 0.16f, 0.12f, 0f));
        STATIC.add(new RBox(x, 2.98f, cz, 0.39f, 0.16f, len, 0.18f, 0.14f, 0.10f, 0f));
        // Papel de parede: listras verticais discretas.
        for (float z = z1 + 0.55f; z < z2 - 0.2f; z += 1.1f) {
            STATIC.add(new RBox(x, 1.95f, z, 0.325f, 2.1f, 0.16f, 0.36f, 0.31f, 0.30f, 0f));
        }
    }

    private static void wallH(float z, float x1, float x2) {
        float cx = (x1 + x2) / 2f, len = Math.abs(x2 - x1);
        if (len < 0.05f) return;
        Logic.Box box = new Logic.Box(x1, x2, z - 0.15f, z + 0.15f);
        COLLISION.add(box); LOS_BLOCKERS.add(box);
        STATIC.add(new RBox(cx, WALL_H / 2f, z, len, WALL_H, 0.3f, 0.40f, 0.36f, 0.31f, 0f));
        STATIC.add(new RBox(cx, 0.42f, z, len, 0.84f, 0.37f, 0.21f, 0.16f, 0.12f, 0f));
        STATIC.add(new RBox(cx, 2.98f, z, len, 0.16f, 0.39f, 0.18f, 0.14f, 0.10f, 0f));
        for (float x = x1 + 0.55f; x < x2 - 0.2f; x += 1.1f) {
            STATIC.add(new RBox(x, 1.95f, z, 0.16f, 2.1f, 0.325f, 0.36f, 0.31f, 0.30f, 0f));
        }
    }

    /** Parede vertical com portas (vaos) nos centros dados. */
    private static void wallVDoors(float x, float[] doorCenters) {
        float prev = MIN_Z;
        for (float d : doorCenters) {
            wallV(x, prev, d - 0.75f);
            prev = d + 0.75f;
            doorFrameV(x, d);
        }
        wallV(x, prev, MAX_Z);
    }

    private static void wallHDoors(float z, float[] doorCenters) {
        float prev = MIN_X;
        for (float d : doorCenters) {
            wallH(z, prev, d - 0.75f);
            prev = d + 0.75f;
            doorFrameH(z, d);
        }
        wallH(z, prev, MAX_X);
    }

    private static void doorFrameH(float z, float cx) {
        STATIC.add(new RBox(cx - 0.8f, 1.15f, z, 0.13f, 2.3f, 0.44f, 0.28f, 0.19f, 0.11f, 0f));
        STATIC.add(new RBox(cx + 0.8f, 1.15f, z, 0.13f, 2.3f, 0.44f, 0.28f, 0.19f, 0.11f, 0f));
        STATIC.add(new RBox(cx, 2.36f, z, 1.73f, 0.15f, 0.44f, 0.28f, 0.19f, 0.11f, 0f));
        // Porta entreaberta encostada na parede (visual, não bloqueia o vao).
        STATIC.add(new RBox(cx - 1.12f, 1.12f, z + 0.34f, 0.72f, 2.24f, 0.07f,
                0.30f, 0.21f, 0.13f, 0f, 0.5f, 0f));
        STATIC.add(new RBox(cx - 0.86f, 1.05f, z + 0.52f, 0.09f, 0.09f, 0.09f,
                0.65f, 0.55f, 0.25f, 0.15f));
    }

    private static void doorFrameV(float x, float cz) {
        STATIC.add(new RBox(x, 1.15f, cz - 0.8f, 0.44f, 2.3f, 0.13f, 0.28f, 0.19f, 0.11f, 0f));
        STATIC.add(new RBox(x, 1.15f, cz + 0.8f, 0.44f, 2.3f, 0.13f, 0.28f, 0.19f, 0.11f, 0f));
        STATIC.add(new RBox(x, 2.36f, cz, 0.44f, 0.15f, 1.73f, 0.28f, 0.19f, 0.11f, 0f));
        STATIC.add(new RBox(x + 0.34f, 1.12f, cz - 1.12f, 0.07f, 2.24f, 0.72f,
                0.30f, 0.21f, 0.13f, 0f, -0.5f, 0f));
        STATIC.add(new RBox(x + 0.52f, 1.05f, cz - 0.86f, 0.09f, 0.09f, 0.09f,
                0.65f, 0.55f, 0.25f, 0.15f));
    }

    private static void buildWalls() {
        float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
        float[] rows = {-6.7f, 0f, 6.7f};
        // Perimetro (norte tem o vao da porta de saída).
        wallH(MIN_Z, MIN_X, EXIT_X - 0.7f);
        wallH(MIN_Z, EXIT_X + 0.7f, MAX_X);
        // Parede sul com duas portas dos fundos para o quintal.
        wallH(MAX_Z, MIN_X, -4.0f);
        wallH(MAX_Z, -2.5f, 9.0f);
        wallH(MAX_Z, 10.5f, MAX_X);
        doorFrameH(MAX_Z, -3.25f);
        doorFrameH(MAX_Z, 9.75f);
        // Varandas das portas dos fundos (degrau + lampada fraca).
        for (float dx : new float[]{-3.25f, 9.75f}) {
            STATIC.add(new RBox(dx, 0.06f, MAX_Z + 0.75f, 2.2f, 0.12f, 1.5f,
                    0.24f, 0.20f, 0.16f, 0f));
            STATIC.add(new RBox(dx, 2.62f, MAX_Z + 0.22f, 0.34f, 0.2f, 0.14f,
                    0.95f, 0.72f, 0.35f, 0.85f));
        }
        wallV(MIN_X, MIN_Z, MAX_Z);
        wallV(MAX_X, MIN_Z, MAX_Z);
        // Divisorias com portas em todos os cômodos: voltas de fuga.
        for (float x : new float[]{-6.5f, 0f, 6.5f}) wallVDoors(x, rows);
        for (float z : new float[]{-3.35f, 3.35f}) wallHDoors(z, cols);
        // Divisorias parciais (menos quadrado): canto de leitura da sala,
        // divisoria da área de serviço e arco do corredor.
        wallV(-7.6f, 8.6f, MAX_Z);
        wallH(5.1f, 10.6f, MAX_X);
        // Pilares do corredor central (octogonais aproximados).
        for (float px : new float[]{-5.6f, -0.9f}) {
            for (float pz : new float[]{-2.5f, 2.5f}) {
                STATIC.add(new RBox(px, WALL_H / 2f, pz, 0.42f, WALL_H, 0.42f,
                        0.34f, 0.29f, 0.24f, 0f, 0.785f, 0f));
                COLLISION.add(new Logic.Box(px - 0.24f, px + 0.24f, pz - 0.24f, pz + 0.24f));
            }
        }
    }

    // ---------- chão / teto ----------
    private static void buildFloors() {
        float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
        float[] rows = {-6.7f, 0f, 6.7f};
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 4; c++) {
                int idx = r * 4 + c;
                float cx = cols[c], cz = rows[r];
                boolean tile = idx == 1 || idx == 9 || idx == 11;   // banheiro/cozinha/serviço
                boolean carpet = idx == 4;                          // parquinho
                if (tile) {
                    for (int i = 0; i < 8; i++) for (int j = 0; j < 8; j++) {
                        float shade = ((i + j) % 2 == 0) ? 0.30f : 0.20f;
                        STATIC.add(new RBox(cx - 2.85f + i * 0.815f, -0.05f,
                                cz - 2.95f + j * 0.845f, 0.79f, 0.1f, 0.82f,
                                shade, shade * 0.96f, shade * 0.9f, 0f));
                    }
                } else if (carpet) {
                    // Carpete colorido gasto do quarto da criança.
                    float[][] colsRgb = {{0.30f, 0.16f, 0.18f}, {0.15f, 0.22f, 0.30f},
                            {0.28f, 0.24f, 0.12f}, {0.14f, 0.26f, 0.18f}};
                    for (int i = 0; i < 6; i++) for (int j = 0; j < 6; j++) {
                        float[] col = colsRgb[(i * 7 + j * 3) % 4];
                        STATIC.add(new RBox(cx - 2.7f + i * 1.08f, -0.045f,
                                cz - 2.8f + j * 1.12f, 1.05f, 0.09f, 1.09f,
                                col[0], col[1], col[2], 0f));
                    }
                } else {
                    for (int i = 0; i < 10; i++) {
                        float shade = 0.22f + ((i * 37 + idx * 11) % 5) * 0.02f;
                        STATIC.add(new RBox(cx - 2.95f + i * 0.655f, -0.05f, cz,
                                0.63f, 0.1f, 6.7f, shade, shade * 0.72f, shade * 0.5f, 0f));
                    }
                }
            }
        }
    }

    private static void buildCeiling() {
        STATIC.add(new RBox(0f, WALL_H + 0.05f, 0f, 26.6f, 0.1f, 20.6f,
                0.15f, 0.14f, 0.13f, 0f));
        for (float bx : new float[]{-9.75f, -3.25f, 3.25f, 9.75f}) {
            STATIC.add(new RBox(bx, WALL_H - 0.09f, 0f, 0.24f, 0.18f, 20f,
                    0.20f, 0.14f, 0.09f, 0f));
        }
        // Luminaria de teto em cada comodo (modelo real); as que tem luz
        // de verdade estão em CEILING_LIGHTS, o resto está apagado/quebrado.
        float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
        float[] rows = {-6.7f, 0f, 6.7f};
        for (float cz : rows) for (float cx : cols) {
            PLACEMENTS.add(new ModelPlace("lampSquareCeiling", cx, WALL_H - 0.58f, cz,
                    0f, 2.5f, true));
            STATIC.add(new RBox(cx, WALL_H - 0.03f, cz, 0.1f, 0.1f, 0.1f,
                    0.2f, 0.2f, 0.2f, 0f));
        }
        PLACEMENTS.add(new ModelPlace("ceilingFan", -9.75f, WALL_H - 0.42f, 6.7f, 0f, 2.6f, true));
        PLACEMENTS.add(new ModelPlace("ceilingFan", -9.75f, WALL_H - 0.42f, 0f, 0.7f, 2.6f, true));
        // Arandelas no corredor.
        for (float z : new float[]{-2.2f, 2.2f}) {
            PLACEMENTS.add(new ModelPlace("lampWall", -6.28f, 2.05f, z, 1.57f, 2.2f, true));
            PLACEMENTS.add(new ModelPlace("lampWall", -0.22f, 2.05f, z, -1.57f, 2.2f, true));
        }
    }

    // ---------- móveis ----------
    private static void fm(String model, float cx, float cz, float rotY,
                           float scale, float sx, float sz) {
        fm(model, cx, 0f, cz, rotY, scale, sx, sz);
    }
    private static void fm(String model, float cx, float cy, float cz, float rotY,
                           float scale, float sx, float sz) {
        if (sx > 0 && sz > 0) {
            COLLISION.add(new Logic.Box(cx - sx / 2f, cx + sx / 2f, cz - sz / 2f, cz + sz / 2f));
        }
        PLACEMENTS.add(new ModelPlace(model, cx, cy, cz, rotY, scale, false));
    }
    private static void deco(String model, float cx, float cy, float cz, float rotY, float scale) {
        PLACEMENTS.add(new ModelPlace(model, cx, cy, cz, rotY, scale, true));
    }

    private static void buildFurniture() {
        float E = 1.57f, PI = 3.14f;
        // ===== 8 SALA DE ESTAR (spawn) =====
        fm("loungeSofa", -12.35f, 6.7f, E, 2.3f, 1.0f, 2.4f);
        fm("tableCoffee", -11.15f, 6.7f, E, 2.0f, 0.9f, 1.4f);
        fm("cabinetTelevisionDoors", -6.95f, 4.95f, -E, 2.0f, 0.7f, 1.7f);
        deco("televisionModern", -6.95f, 0.64f, 4.95f, -E, 1.9f);
        fm("bookcaseOpen", -11.8f, 9.55f, PI, 2.1f, 0.9f, 0.55f);
        fm("bookcaseOpen", -10.75f, 9.55f, PI, 2.1f, 0.9f, 0.55f);
        fm("loungeChairRelax", -8.6f, 9.3f, 3.14f - 0.5f, 2.0f, 1.0f, 1.35f);
        fm("loungeDesignSofa", -11.35f, 4.1f, 0f, 1.9f, 2.15f, 0.85f);
        deco("rugRectangle", -10.6f, 0.01f, 6.7f, 0f, 2.4f);
        deco("lampRoundFloor", -12.45f, 0f, 8.9f, 0f, 2.0f);
        deco("pottedPlant", -7.1f, 0f, 9.35f, 0f, 1.9f);
        deco("pillowBlue", -12.35f, 0.66f, 5.95f, E, 1.4f); // ursinho e dinamico (some ao pegar)
        deco("books", -11.15f, 0.47f, 6.35f, 0.4f, 1.6f);
        deco("radio", -6.95f, 0.64f, 5.9f, -E, 1.5f);
        deco("speaker", -7.0f, 0f, 3.95f, -E, 1.9f);
        deco("pillowBlue", -12.3f, 0.62f, 7.5f, 0.3f, 1.8f);

        // ===== 9 COZINHA ===== (vao livre em x=-3.25: porta dos fundos)
        fm("kitchenStove", -5.6f, 9.5f, PI, 2.1f, 0.95f, 0.95f);
        fm("kitchenSink", -4.65f, 9.5f, PI, 2.1f, 0.95f, 0.95f);
        fm("kitchenCabinet", -1.55f, 9.5f, PI, 2.1f, 0.95f, 0.95f);
        fm("kitchenFridge", -0.55f, 9.45f, PI, 2.1f, 0.95f, 0.8f);
        deco("kitchenCabinetUpper", -5.6f, 1.8f, 9.62f, PI, 2.1f);
        deco("kitchenCabinetUpper", -1.55f, 1.8f, 9.62f, PI, 2.1f);
        deco("hoodModern", -5.6f, 1.9f, 9.6f, PI, 2.1f);
        deco("kitchenMicrowave", -1.55f, 0.97f, 9.55f, PI, 1.9f);
        deco("toaster", -4.65f, 0.97f, 9.55f, 0.3f, 1.6f);
        fm("kitchenBar", -5.3f, 8.25f, E, 2.2f, 0.55f, 1.0f);
        fm("kitchenBar", -4.2f, 8.25f, E, 2.2f, 0.55f, 1.0f);
        fm("stoolBar", -5.25f, 7.35f, PI, 2.0f, 0.5f, 0.5f);
        fm("stoolBar", -4.15f, 7.35f, PI, 2.0f, 0.5f, 0.5f);
        fm("tableRound", -5.35f, 5.0f, 0f, 2.1f, 1.5f, 1.5f);
        fm("chairRounded", -5.35f, 4.05f, 0f, 2.0f, 0.45f, 0.45f);
        fm("chairRounded", -4.45f, 5.5f, -E, 2.0f, 0.45f, 0.45f);
        deco("trashcan", -0.55f, 0f, 4.0f, 0f, 1.9f);
        deco("plantSmall2", -4.75f, 0.95f, 8.25f, 0f, 2.0f);

        // ===== 10 SALA DE JANTAR =====
        fm("tableCloth", 3.25f, 7.3f, 0f, 2.4f, 2.05f, 1.1f);
        for (float cx : new float[]{2.2f, 4.3f}) {
            // Cadeiras sem colisao: nao prendem jogador nem monstro.
            deco("chair", cx, 0f, 6.35f, 0f, 2.0f);
            deco("chair", cx, 0f, 8.25f, PI, 2.0f);
        }
        fm("bookcaseClosedWide", 6.05f, 5.2f, -E, 2.1f, 0.6f, 1.25f);
        fm("cabinetBedDrawerTable", 5.6f, 9.5f, PI, 2.2f, 1.25f, 0.55f);
        deco("rugRounded", 3.25f, 0.01f, 7.3f, 0f, 2.3f);
        deco("lampRoundFloor", 0.75f, 0f, 9.35f, 0f, 2.0f);
        deco("plantSmall1", 3.25f, 0.82f, 7.3f, 0f, 1.9f);
        deco("speakerSmall", 6.0f, 0f, 9.4f, -0.7f, 1.9f);
        deco("pottedPlant", 0.75f, 0f, 4.1f, 0f, 1.8f);

        // ===== 11 AREA DE SERVICO ===== (vao livre em x=9.75: porta dos fundos)
        fm("washer", 7.55f, 9.5f, PI, 2.0f, 0.85f, 0.85f);
        fm("dryer", 8.42f, 9.5f, PI, 2.0f, 0.85f, 0.85f);
        fm("kitchenSink", 11.55f, 9.5f, PI, 2.0f, 0.9f, 0.9f);
        fm("bookcaseOpen", 12.55f, 5.6f, -E, 2.1f, 0.55f, 0.9f);
        fm("cardboardBoxClosed", 12.3f, 8.9f, 0.2f, 3.4f, 0.85f, 0.85f);
        deco("cardboardBoxOpen", 12.3f, 0.95f, 8.9f, -0.4f, 3.0f);
        fm("cardboardBoxClosed", 12.45f, 9.45f, -0.15f, 2.4f, 0.55f, 0.55f);
        fm("bench", 7.3f, 4.15f, 0f, 2.1f, 0.9f, 0.5f);
        deco("trashcan", 7.1f, 0f, 9.4f, 0f, 1.9f);
        deco("plantSmall3", 12.5f, 0f, 4.0f, 0f, 2.6f);

        // ===== 4 QUARTO DA CRIANCA / MINI PARQUINHO =====
        fm("playSlide", -11.7f, 1.7f, 0.35f, 1.15f, 1.15f, 2.25f);
        fm("playSwing", -8.0f, -1.75f, E, 1.25f, 2.05f, 2.35f);
        fm("playSeesaw", -11.4f, 2.55f, 0.15f, 1.1f, 2.15f, 0.6f);
        fm("playHorse", -12.05f, -1.15f, 0.8f, 0.72f, 1.25f, 1.25f);
        fm("bedBunk", -11.55f, -2.6f, E, 2.2f, 2.5f, 1.3f);
        fm("bookcaseClosedDoors", -12.6f, 0.2f, E, 2.6f, 0.7f, 1.1f); // esconderijo
        deco("rugRound", -9.75f, 0.01f, 0.35f, 0f, 2.6f);
        deco("animalHorse", -10.7f, 0f, -0.55f, 0.9f, 0.85f);
        deco("bear", -8.1f, 0f, 2.75f, -0.6f, 1.5f);
        deco("books", -7.15f, 0f, -2.85f, 0.5f, 2.0f);
        deco("pillowBlue", -11.55f, 0.55f, -2.6f, 0.2f, 1.9f);
        deco("plantSmall2", -7.0f, 0f, 2.9f, 0f, 2.2f);
        // Cerquinha baixa do parquinho (visual + colisao baixa).
        for (float fx = -12.4f; fx <= -7.2f; fx += 0.65f) {
            if (Math.abs(fx + 9.75f) < 0.7f) continue; // portaozinho
            STATIC.add(new RBox(fx, 0.32f, 3.05f, 0.09f, 0.64f, 0.05f,
                    0.42f, 0.30f, 0.22f, 0f));
        }
        STATIC.add(new RBox(-11.05f, 0.55f, 3.05f, 2.9f, 0.07f, 0.06f, 0.42f, 0.30f, 0.22f, 0f));
        STATIC.add(new RBox(-8.45f, 0.55f, 3.05f, 2.9f, 0.07f, 0.06f, 0.42f, 0.30f, 0.22f, 0f));
        COLLISION.add(new Logic.Box(-12.55f, -10.45f, 2.95f, 3.15f));
        COLLISION.add(new Logic.Box(-9.05f, -6.95f, 2.95f, 3.15f));

        // ===== 5 CORREDOR CENTRAL =====
        fm("benchCushion", -4.6f, 2.85f, PI, 2.1f, 0.95f, 0.5f);
        fm("coatRackStanding", -6.0f, -2.8f, 0f, 2.0f, 0.55f, 0.55f);
        fm("bookcaseOpen", -4.7f, -2.9f, 0f, 2.1f, 0.9f, 0.55f);
        fm("cardboardBoxClosed", -1.35f, 2.75f, 0.25f, 2.5f, 0.58f, 0.58f);
        deco("cardboardBoxOpen", -1.35f, 0.7f, 2.75f, -0.3f, 2.3f);
        deco("rugRectangle", -3.25f, 0.01f, 0f, E, 2.7f);
        deco("pottedPlant", -0.65f, 0f, -2.8f, 0f, 1.8f);
        deco("loungeChair", -5.85f, 0f, 2.55f, PI + 0.4f, 1.9f);

        // ===== 6 BIBLIOTECA =====
        fm("bookcaseOpen", 0.85f, -2.9f, 0f, 2.15f, 0.9f, 0.55f);
        fm("bookcaseOpen", 1.8f, -2.9f, 0f, 2.15f, 0.9f, 0.55f);
        fm("bookcaseClosedWide", 5.35f, -2.9f, 0f, 2.15f, 1.25f, 0.55f);
        fm("bookcaseOpen", 0.85f, 2.9f, PI, 2.15f, 0.9f, 0.55f);
        fm("bookcaseOpen", 1.8f, 2.9f, PI, 2.15f, 0.9f, 0.55f);
        fm("desk", 4.9f, -1.15f, -E, 2.0f, 0.85f, 1.55f);
        deco("chairDesk", 3.95f, 0f, -1.15f, E, 1.9f);
        fm("loungeChairRelax", 5.6f, 2.35f, PI - 0.5f, 2.0f, 1.0f, 1.35f);
        deco("rugRounded", 3.25f, 0.01f, 0.4f, 0f, 2.2f);
        deco("lampRoundFloor", 6.0f, 0f, -2.8f, 0f, 2.0f);
        deco("books", 4.9f, 0.78f, -1.6f, 0.3f, 1.7f);
        deco("computerScreen", 4.95f, 0.78f, -0.8f, -E, 1.8f);
        deco("plantSmall3", 0.7f, 0f, -1.6f, 0f, 2.6f);

        // ===== 7 ESCRITORIO =====
        fm("desk", 8.3f, -2.85f, 0f, 2.1f, 1.6f, 0.85f);
        fm("chairDesk", 8.3f, -1.95f, PI, 1.9f, 0.6f, 0.6f);
        fm("bookcaseClosed", 12.55f, 0.6f, -E, 2.15f, 0.55f, 0.9f);
        fm("bookcaseClosedDoors", 12.55f, -1.9f, -E, 2.6f, 0.7f, 1.1f); // esconderijo
        fm("loungeDesignSofa", 7.85f, 2.8f, PI, 1.8f, 2.05f, 0.8f);
        deco("laptop", 8.3f, 0.8f, -2.9f, 0.1f, 1.8f);
        deco("speaker", 7.1f, 0f, -2.8f, 0.5f, 1.9f);
        deco("pottedPlant", 12.45f, 0f, 2.85f, 0f, 1.8f);
        deco("rugRectangle", 9.75f, 0.01f, 0.2f, 0f, 2.1f);
        deco("books", 7.7f, 0.8f, -2.85f, -0.4f, 1.6f);

        // ===== 0 QUARTO DO FUNDO =====
        fm("bedDouble", -11.55f, -8.55f, E, 2.1f, 2.4f, 2.05f);
        fm("sideTableDrawers", -12.5f, -6.9f, E, 1.9f, 0.55f, 1.05f);
        deco("lampRoundTable", -12.5f, 0.73f, -6.55f, 0f, 1.6f);
        fm("bookcaseClosedDoors", -6.95f, -8.8f, -E, 2.6f, 0.7f, 1.1f); // esconderijo
        fm("cabinetBedDrawerTable", -8.3f, -9.5f, 0f, 2.2f, 1.25f, 0.55f);
        fm("loungeChair", -7.3f, -4.15f, PI + 0.6f, 1.95f, 0.95f, 0.85f);
        deco("rugRounded", -10.2f, 0.01f, -6.6f, E, 2.1f);
        deco("bear", -11.55f, 0.82f, -9.15f, 0.2f, 1.25f);
        deco("pottedPlant", -12.45f, 0f, -3.95f, 0f, 1.7f);

        // ===== 1 BANHEIRO =====
        fm("bathtub", -5.25f, -9.3f, 0f, 1.9f, 2.3f, 1.1f);
        fm("shower", -0.75f, -9.25f, PI, 2.0f, 1.15f, 1.2f); // esconderijo (box)
        fm("toilet", -2.15f, -9.45f, PI, 1.9f, 0.6f, 0.95f);
        fm("bathroomSink", -3.6f, -9.5f, 0f, 2.0f, 0.75f, 0.65f);
        deco("bathroomMirror", -3.6f, 1.4f, -9.82f, 0f, 2.0f);
        deco("bathroomCabinet", -4.6f, 1.55f, -9.72f, 0f, 2.0f);
        deco("rugRound", -3.25f, 0.01f, -7.6f, 0f, 1.9f);
        deco("plantSmall1", -6.0f, 0f, -3.9f, 0f, 2.4f);
        // Cortina do box (visual; esconderijo fica atras dela).
        STATIC.add(new RBox(-0.75f, 1.15f, -8.62f, 1.15f, 2.3f, 0.06f,
                0.30f, 0.38f, 0.42f, 0f, 0.06f, 0.03f));

        // ===== 2 DESPENSA =====
        fm("bookcaseOpen", 1.35f, -9.55f, 0f, 2.15f, 0.9f, 0.55f);
        fm("bookcaseOpen", 2.3f, -9.55f, 0f, 2.15f, 0.9f, 0.55f);
        fm("bookcaseOpen", 3.25f, -9.55f, 0f, 2.15f, 0.9f, 0.55f);
        fm("kitchenFridge", 0.8f, -8.85f, E, 2.0f, 0.8f, 0.95f);
        fm("cardboardBoxClosed", 5.7f, -9.35f, 0.15f, 2.7f, 0.62f, 0.62f);
        deco("cardboardBoxClosed", 5.7f, 0.75f, -9.35f, 0.8f, 2.3f);
        fm("cardboardBoxClosed", 0.85f, -4.15f, -0.2f, 2.5f, 0.58f, 0.58f);
        fm("bench", 1.9f, -4.0f, 0f, 2.1f, 0.9f, 0.5f);
        deco("trashcan", 6.0f, 0f, -4.0f, 0f, 1.9f);
        // Quadro do disjuntor na parede leste.
        STATIC.add(new RBox(6.32f, 1.55f, -6.7f, 0.12f, 0.78f, 0.54f,
                0.20f, 0.22f, 0.24f, 0.015f));
        STATIC.add(new RBox(6.24f, 1.55f, -6.7f, 0.06f, 0.26f, 0.12f,
                0.55f, 0.20f, 0.12f, 0.10f));

        // ===== 3 QUARTO DA SAIDA =====
        fm("bedSingle", 12.25f, -6.2f, E, 2.1f, 2.4f, 1.3f); // esconderijo embaixo
        fm("desk", 7.65f, -9.45f, 0f, 2.0f, 1.55f, 0.85f);
        fm("chairDesk", 7.65f, -8.55f, PI, 1.9f, 0.6f, 0.6f);
        fm("bookcaseClosedDoors", 12.55f, -4.15f, -E, 2.5f, 0.7f, 1.1f);
        deco("laptop", 7.65f, 0.78f, -9.5f, 0.15f, 1.7f);
        deco("lampRoundTable", 8.25f, 0.78f, -9.55f, 0f, 1.6f);
        deco("rugRectangle", 9.9f, 0.01f, -7.3f, E, 2.0f);
        deco("bear", 12.25f, 0.8f, -6.85f, -0.4f, 1.2f);
        deco("pottedPlant", 6.95f, 0f, -3.95f, 0f, 1.8f);
    }

    // ---------- detalhes ----------
    private static void buildDetails() {
        // Janelas com luar + cortinas (as da tarefa sao WINDOWS).
        float[][] win = {
            {-9.75f, 9.84f, 0}, {3.25f, 9.84f, 0},
            {-3.25f, -9.84f, 0}, {-9.75f, -9.84f, 0}, {3.25f, -9.84f, 0},
            {-12.84f, -2.2f, 1}, {-12.84f, 6.7f, 1},
            {12.84f, 6.7f, 1}, {12.84f, -6.7f, 1},
        };
        for (float[] w : win) {
            boolean vertical = w[2] == 1;
            float sx = vertical ? 0.06f : 1.6f, sz = vertical ? 1.6f : 0.06f;
            STATIC.add(new RBox(w[0], 1.85f, w[1], sx, 1.6f, sz,
                    0.16f, 0.23f, 0.34f, 0.12f));
            STATIC.add(new RBox(w[0], 1.85f, w[1], vertical ? 0.09f : 0.09f, 1.6f,
                    vertical ? 0.09f : 0.09f, 0.14f, 0.10f, 0.07f, 0f));
            STATIC.add(new RBox(w[0], 1.85f, w[1], sx, 0.09f, sz,
                    0.14f, 0.10f, 0.07f, 0f));
            float inward = (Math.abs(w[1]) > Math.abs(w[0]))
                    ? (w[1] > 0 ? -0.14f : 0.14f) : 0f;
            float inwardX = (Math.abs(w[0]) >= Math.abs(w[1]))
                    ? (w[0] > 0 ? -0.14f : 0.14f) : 0f;
            for (int side = -1; side <= 1; side += 2) {
                float cx = w[0] + inwardX + (vertical ? 0 : 0.92f * side);
                float cz = w[1] + inward + (vertical ? 0.92f * side : 0);
                STATIC.add(new RBox(cx, 1.8f, cz, vertical ? 0.06f : 0.3f, 2.05f,
                        vertical ? 0.3f : 0.06f, 0.22f, 0.11f, 0.15f, 0f,
                        0f, 0.04f * side));
            }
        }
        // Quadros tortos, manchas e rachaduras nas paredes.
        float[][] pics = {
            {-9.75f, 3.18f, 0}, {-3.25f, 3.18f, 0}, {3.25f, -3.52f, 0},
            {9.75f, 3.18f, 0}, {-9.75f, -3.52f, 0}, {9.75f, -3.52f, 0},
        };
        for (int i = 0; i < pics.length; i++) {
            float tilt = (i % 2 == 0 ? 0.07f : -0.09f);
            STATIC.add(new RBox(pics[i][0], 1.9f, pics[i][1], 1.0f, 1.25f, 0.06f,
                    0.28f, 0.19f, 0.10f, 0f, 0f, tilt));
            STATIC.add(new RBox(pics[i][0], 1.9f, pics[i][1] + (pics[i][1] > 0 ? -0.02f : 0.02f),
                    0.82f, 1.06f, 0.04f, 0.13f, 0.16f, 0.20f, 0.03f, 0f, tilt));
        }
        float[][] stains = {
            {-12.82f, 2.2f, 8.6f}, {-6.68f, 1.6f, -6.0f}, {0.18f, 2.4f, 8.8f},
            {6.68f, 1.8f, 1.8f}, {12.82f, 2.3f, -8.6f}, {-3.0f, 2.5f, -9.82f},
        };
        for (float[] s : stains) {
            boolean vertical = Math.abs(s[0]) > 6.6f || Math.abs(s[0] % 6.5f) < 0.3f;
            STATIC.add(new RBox(s[0], s[1], s[2], vertical ? 0.05f : 0.9f, 1.1f,
                    vertical ? 0.9f : 0.05f, 0.16f, 0.14f, 0.11f, 0f, 0f, 0.12f));
        }
        // Porta de saída + luzinha verde.
        STATIC.add(new RBox(EXIT_X, 1.18f, -10f, 1.4f, 2.36f, 0.16f, 0.20f, 0.28f, 0.22f, 0f));
        STATIC.add(new RBox(EXIT_X, 1.18f, -9.9f, 1.05f, 2.0f, 0.05f, 0.16f, 0.22f, 0.18f, 0f));
        STATIC.add(new RBox(EXIT_X + 0.5f, 1.05f, -9.86f, 0.1f, 0.1f, 0.1f,
                0.7f, 0.6f, 0.25f, 0.2f));
        STATIC.add(new RBox(EXIT_X, 2.62f, -9.84f, 0.8f, 0.2f, 0.09f, 0.15f, 0.8f, 0.3f, 0.9f));
        Logic.Box exitBox = new Logic.Box(EXIT_X - 0.7f, EXIT_X + 0.7f, -10.15f, -9.85f);
        COLLISION.add(exitBox); LOS_BLOCKERS.add(exitBox);
        // Bilhetes no cenario.
        for (float[] n : NOTES) {
            boolean vertical = n[2] == 1;
            STATIC.add(new RBox(n[0], 1.42f, n[1], vertical ? 0.035f : 0.32f, 0.42f,
                    vertical ? 0.32f : 0.035f, 0.62f, 0.58f, 0.48f, 0.045f, 0f, 0.05f));
            // Riscos de escrita: papel não é retângulo branco chapado.
            for (int line = 0; line < 3; line++) {
                float ly = 1.52f - line * 0.11f;
                STATIC.add(new RBox(n[0] + (vertical ? (n[0] < 0 ? 0.025f : -0.025f) : 0f),
                        ly, n[1] + (vertical ? 0f : (n[1] > 5f ? -0.025f : 0.025f)),
                        vertical ? 0.02f : 0.22f, 0.025f,
                        vertical ? 0.22f : 0.02f, 0.20f, 0.17f, 0.14f, 0.02f, 0f, 0.05f));
            }
        }
        // Mesinhas/suportes das velas (a vela em si e dinamica).
        fm("sideTable", 5.6f, 9.42f, 3.14f, 1.9f, 0.95f, 0.5f);
        fm("sideTable", -1.05f, -2.82f, 0f, 1.9f, 0.95f, 0.5f);
        fm("sideTable", 6.0f, 1.15f, -1.57f, 1.9f, 0.5f, 0.95f);
    }


    // ---------- quintal noturno (0.4.0) ----------
    private static void fenceV(float x, float z1, float z2) {
        Logic.Box box = new Logic.Box(x - 0.12f, x + 0.12f, z1, z2);
        COLLISION.add(box); LOS_BLOCKERS.add(box);
        for (float z = z1 + 0.3f; z < z2; z += 0.62f) {
            float tilt = ((int) (z * 7) % 5 - 2) * 0.03f;
            STATIC.add(new RBox(x, 0.85f, z, 0.07f, 1.7f, 0.34f,
                    0.23f, 0.18f, 0.13f, 0f, 0f, tilt));
        }
        STATIC.add(new RBox(x, 1.35f, (z1 + z2) / 2f, 0.06f, 0.12f, z2 - z1,
                0.19f, 0.15f, 0.11f, 0f));
        STATIC.add(new RBox(x, 0.45f, (z1 + z2) / 2f, 0.06f, 0.12f, z2 - z1,
                0.19f, 0.15f, 0.11f, 0f));
    }

    private static void fenceH(float z, float x1, float x2) {
        Logic.Box box = new Logic.Box(x1, x2, z - 0.12f, z + 0.12f);
        COLLISION.add(box); LOS_BLOCKERS.add(box);
        for (float x = x1 + 0.3f; x < x2; x += 0.62f) {
            float tilt = ((int) (x * 7) % 5 - 2) * 0.03f;
            STATIC.add(new RBox(x, 0.85f, z, 0.34f, 1.7f, 0.07f,
                    0.23f, 0.18f, 0.13f, 0f, 0f, tilt));
        }
        STATIC.add(new RBox((x1 + x2) / 2f, 1.35f, z, x2 - x1, 0.12f, 0.06f,
                0.19f, 0.15f, 0.11f, 0f));
        STATIC.add(new RBox((x1 + x2) / 2f, 0.45f, z, x2 - x1, 0.12f, 0.06f,
                0.19f, 0.15f, 0.11f, 0f));
    }

    private static void tree(float x, float z, float scale) {
        COLLISION.add(new Logic.Box(x - 0.3f, x + 0.3f, z - 0.3f, z + 0.3f));
        LOS_BLOCKERS.add(new Logic.Box(x - 0.35f, x + 0.35f, z - 0.35f, z + 0.35f));
        STATIC.add(new RBox(x, 1.5f * scale, z, 0.42f * scale, 3.0f * scale,
                0.42f * scale, 0.16f, 0.12f, 0.09f, 0f, 0.4f, 0.05f));
        // Galhos tortos + copa escura em blocos girados (menos quadrado).
        for (int i = 0; i < 5; i++) {
            float ang = i * 1.256f;
            float bx = x + (float) Math.cos(ang) * 0.85f * scale;
            float bz = z + (float) Math.sin(ang) * 0.85f * scale;
            STATIC.add(new RBox(bx, (2.9f + (i % 2) * 0.5f) * scale, bz,
                    1.15f * scale, 0.22f * scale, 0.22f * scale,
                    0.15f, 0.11f, 0.08f, 0f, -ang, 0.55f));
            STATIC.add(new RBox(bx * 0.6f + x * 0.4f, (3.7f + (i % 3) * 0.45f) * scale,
                    bz * 0.6f + z * 0.4f, 1.7f * scale, 1.25f * scale, 1.7f * scale,
                    0.05f, 0.10f, 0.06f, 0f, ang, 0.35f));
        }
        STATIC.add(new RBox(x, 4.6f * scale, z, 1.9f * scale, 1.5f * scale,
                1.9f * scale, 0.045f, 0.09f, 0.055f, 0f, 0.7f, 0.2f));
    }

    private static void buildYard() {
        // Chao do quintal: grama/terra escura em manchas + caminho de pedras.
        for (int i = 0; i < 13; i++) {
            for (int j = 0; j < 5; j++) {
                float shade = 0.05f + ((i * 31 + j * 17) % 5) * 0.012f;
                STATIC.add(new RBox(-12f + i * 2f, -0.06f, 10.9f + j * 1.85f,
                        2.02f, 0.1f, 1.87f, shade * 0.7f, shade * 1.5f, shade * 0.75f, 0f));
            }
        }
        for (float dx : new float[]{-3.25f, 9.75f}) {
            for (int j = 0; j < 6; j++) {
                STATIC.add(new RBox(dx + ((j % 2) - 0.5f) * 0.24f, 0.005f,
                        11.4f + j * 1.05f, 0.85f, 0.05f, 0.62f,
                        0.20f, 0.20f, 0.21f, 0.02f, (j % 3 - 1) * 0.2f, 0f));
            }
        }
        // Pocas refletindo o luar/trovao.
        for (float[] p : new float[][]{{-7.5f, 15.8f}, {1.5f, 12.3f}, {6.2f, 17.2f}}) {
            STATIC.add(new RBox(p[0], 0.012f, p[1], 1.7f, 0.025f, 1.1f,
                    0.16f, 0.22f, 0.34f, 0.28f, 0.4f, 0f));
        }
        // Cerca do quintal (fundo e laterais) + portao trancado no fundo.
        fenceH(YARD_MAX_Z, MIN_X, MAX_X);
        fenceV(MIN_X, MAX_Z, YARD_MAX_Z);
        fenceV(MAX_X, MAX_Z, YARD_MAX_Z);
        STATIC.add(new RBox(0f, 1.0f, YARD_MAX_Z - 0.18f, 1.5f, 1.55f, 0.09f,
                0.26f, 0.19f, 0.12f, 0f, 0f, 0.04f));
        STATIC.add(new RBox(0.55f, 1.05f, YARD_MAX_Z - 0.3f, 0.14f, 0.2f, 0.08f,
                0.55f, 0.48f, 0.2f, 0.2f));
        // Arvores mortas/vivas do quintal.
        tree(-11.2f, 16.8f, 1.15f);
        tree(-5.8f, 17.9f, 0.95f);
        tree(1.8f, 17.4f, 1.25f);
        tree(6.4f, 12.0f, 0.9f);
        tree(-12.2f, 12.9f, 0.8f);
        // Casinha de cachorro (esconderijo agachado).
        STATIC.add(new RBox(-12.25f, 0.5f, 11.55f, 0.12f, 1.0f, 1.3f, 0.30f, 0.20f, 0.13f, 0f));
        STATIC.add(new RBox(-10.75f, 0.5f, 11.55f, 0.12f, 1.0f, 1.3f, 0.30f, 0.20f, 0.13f, 0f));
        STATIC.add(new RBox(-11.5f, 0.5f, 10.95f, 1.6f, 1.0f, 0.12f, 0.28f, 0.19f, 0.12f, 0f));
        STATIC.add(new RBox(-11.5f, 1.22f, 11.4f, 1.85f, 0.1f, 1.05f, 0.20f, 0.13f, 0.10f, 0f, 0f, 0.5f));
        STATIC.add(new RBox(-11.5f, 1.22f, 11.72f, 1.85f, 0.1f, 1.05f, 0.18f, 0.12f, 0.09f, 0f, 0f, -0.5f));
        COLLISION.add(new Logic.Box(-12.35f, -12.05f, 10.85f, 12.25f));
        COLLISION.add(new Logic.Box(-10.95f, -10.65f, 10.85f, 12.25f));
        COLLISION.add(new Logic.Box(-12.35f, -10.65f, 10.8f, 11.1f));
        // Galpao do quintal (leste): paredes, telhado, abertura a oeste.
        float sx0 = 8.1f, sx1 = 12.7f, sz0 = 12.7f, sz1 = 17.7f;
        Logic.Box shedN = new Logic.Box(sx0, sx1, sz0 - 0.12f, sz0 + 0.12f);
        Logic.Box shedS = new Logic.Box(sx0, sx1, sz1 - 0.12f, sz1 + 0.12f);
        Logic.Box shedE = new Logic.Box(sx1 - 0.12f, sx1 + 0.12f, sz0, sz1);
        Logic.Box shedW1 = new Logic.Box(sx0 - 0.12f, sx0 + 0.12f, sz0, 14.1f);
        Logic.Box shedW2 = new Logic.Box(sx0 - 0.12f, sx0 + 0.12f, 16.3f, sz1);
        for (Logic.Box b : new Logic.Box[]{shedN, shedS, shedE, shedW1, shedW2}) {
            COLLISION.add(b); LOS_BLOCKERS.add(b);
        }
        for (float x = sx0 + 0.35f; x < sx1; x += 0.7f) {
            STATIC.add(new RBox(x, 1.25f, sz0, 0.62f, 2.5f, 0.1f, 0.27f, 0.20f, 0.14f, 0f));
            STATIC.add(new RBox(x, 1.25f, sz1, 0.62f, 2.5f, 0.1f, 0.25f, 0.19f, 0.13f, 0f));
        }
        for (float z = sz0 + 0.35f; z < sz1; z += 0.7f) {
            STATIC.add(new RBox(sx1, 1.25f, z, 0.1f, 2.5f, 0.62f, 0.26f, 0.19f, 0.13f, 0f));
            if (z < 13.95f || z > 16.45f) {
                STATIC.add(new RBox(sx0, 1.25f, z, 0.1f, 2.5f, 0.62f, 0.28f, 0.21f, 0.14f, 0f));
            }
        }
        STATIC.add(new RBox((sx0 + sx1) / 2f - 0.4f, 2.95f, (sz0 + sz1) / 2f,
                3.1f, 0.12f, 5.5f, 0.16f, 0.12f, 0.10f, 0f, 0f, 0.42f));
        STATIC.add(new RBox((sx0 + sx1) / 2f + 0.4f, 2.95f, (sz0 + sz1) / 2f,
                3.1f, 0.12f, 5.5f, 0.14f, 0.11f, 0.09f, 0f, 0f, -0.42f));
        fm("cardboardBoxClosed", 11.9f, 13.6f, 0.2f, 2.8f, 0.65f, 0.65f);
        deco("cardboardBoxOpen", 11.9f, 0.8f, 13.6f, -0.5f, 2.5f);
        fm("bench", 9.0f, 17.0f, 0f, 2.1f, 0.95f, 0.5f);
        deco("trashcan", 8.75f, 0f, 13.3f, 0f, 1.9f);
        // Varal com roupa velha (tecido animado no render dinamico).
        for (float px : new float[]{-8.6f, -4.6f}) {
            STATIC.add(new RBox(px, 1.05f, 13.4f, 0.09f, 2.1f, 0.09f, 0.30f, 0.24f, 0.18f, 0f));
            COLLISION.add(new Logic.Box(px - 0.14f, px + 0.14f, 13.26f, 13.54f));
        }
        STATIC.add(new RBox(-6.6f, 2.05f, 13.4f, 4.05f, 0.03f, 0.03f, 0.5f, 0.5f, 0.48f, 0.05f));
        // Brinquedos velhos, banco, plantas e caixas do quintal.
        fm("playHorse", -1.6f, 15.6f, 0.7f, 0.62f, 1.1f, 1.1f);
        fm("benchCushion", -9.9f, 10.75f, 0f, 2.0f, 0.95f, 0.5f);
        fm("cardboardBoxClosed", 4.9f, 11.0f, -0.2f, 2.6f, 0.6f, 0.6f);
        deco("pottedPlant", -4.35f, 0f, 10.7f, 0f, 1.9f);
        deco("pottedPlant", 8.65f, 0f, 10.7f, 0f, 1.9f);
        deco("plantSmall3", -12.4f, 0f, 18.4f, 0f, 3.0f);
        deco("plantSmall3", 12.4f, 0f, 11.0f, 0f, 3.0f);
        deco("animalHorse", 2.8f, 0f, 13.9f, -0.8f, 0.8f);
        // Grama alta: tufos cruzados deterministicos.
        for (int i = 0; i < 90; i++) {
            float gx = -12.6f + ((i * 37) % 250) / 10f;
            float gz = 10.6f + ((i * 53) % 82) / 10f;
            if (Math.abs(gx + 3.25f) < 0.8f || Math.abs(gx - 9.75f) < 0.8f) continue;
            float h = 0.32f + (i % 4) * 0.07f;
            STATIC.add(new RBox(gx, h / 2f, gz, 0.30f, h, 0.035f,
                    0.07f, 0.16f, 0.08f, 0f, (i % 6) * 0.5f, 0.16f));
        }
    }

    // ---------- partes amaldiçoadas / sangue (0.4.0) ----------
    private static void blood(float x, float z, float sx, float sz, float rot) {
        STATIC.add(new RBox(x, 0.018f, z, sx, 0.03f, sz,
                0.16f, 0.015f, 0.015f, 0.02f, rot, 0f));
    }

    private static void buildCursed() {
        // Rastro de sangue seco da porta dos fundos ate o galpao.
        float[][] trail = {{-3.25f, 11.2f}, {-1.8f, 12.1f}, {-0.2f, 12.8f},
                {1.6f, 13.4f}, {3.4f, 14.0f}, {5.2f, 14.5f}, {7.0f, 15.0f},
                {8.6f, 15.2f}};
        for (int i = 0; i < trail.length; i++) {
            blood(trail[i][0], trail[i][1], 0.55f + (i % 3) * 0.16f,
                    0.4f + (i % 2) * 0.2f, i * 0.7f);
        }
        blood(-3.4f, -7.4f, 1.15f, 0.8f, 0.4f);   // banheiro
        blood(3.25f, 6.55f, 0.9f, 0.65f, -0.3f);  // sala de jantar
        blood(-9.7f, -5.6f, 1.3f, 0.9f, 0.9f);    // quarto do fundo
        // Maos ensanguentadas na parede do corredor.
        for (float[] h : new float[][]{{-6.32f, 1.55f, 1.4f}, {-6.32f, 1.35f, 1.75f},
                {6.68f, 1.6f, -4.6f}}) {
            STATIC.add(new RBox(h[0], h[1], h[2], 0.05f, 0.34f, 0.26f,
                    0.20f, 0.02f, 0.02f, 0.03f, 0f, 0.25f));
            for (int f = -1; f <= 1; f++) {
                STATIC.add(new RBox(h[0], h[1] + 0.26f, h[2] + f * 0.09f,
                        0.05f, 0.2f, 0.05f, 0.20f, 0.02f, 0.02f, 0.03f, 0f, f * 0.2f));
            }
        }
        // Altar amaldiçoado no canto da biblioteca: circulo, velas negras.
        float ax = 1.15f, az = 1.9f;
        for (int i = 0; i < 12; i++) {
            double ang = i * Math.PI / 6;
            STATIC.add(new RBox(ax + (float) Math.cos(ang) * 0.95f, 0.02f,
                    az + (float) Math.sin(ang) * 0.95f, 0.34f, 0.03f, 0.09f,
                    0.30f, 0.05f, 0.05f, 0.10f, (float) -ang, 0f));
        }
        STATIC.add(new RBox(ax, 0.02f, az, 1.5f, 0.03f, 0.09f, 0.30f, 0.05f, 0.05f, 0.10f, 0.78f, 0f));
        STATIC.add(new RBox(ax, 0.02f, az, 1.5f, 0.03f, 0.09f, 0.30f, 0.05f, 0.05f, 0.10f, -0.78f, 0f));
        // Altar no quintal, junto a arvore maior.
        float qx = -10.1f, qz = 17.7f;
        for (int i = 0; i < 12; i++) {
            double ang = i * Math.PI / 6;
            STATIC.add(new RBox(qx + (float) Math.cos(ang) * 1.1f, 0.02f,
                    qz + (float) Math.sin(ang) * 1.1f, 0.4f, 0.03f, 0.1f,
                    0.32f, 0.06f, 0.06f, 0.12f, (float) -ang, 0f));
        }
        STATIC.add(new RBox(qx, 0.28f, qz, 0.9f, 0.55f, 0.6f, 0.14f, 0.13f, 0.14f, 0f, 0.3f, 0f));
        blood(qx + 0.7f, qz + 0.5f, 0.8f, 0.6f, 0.5f);
        // Fotos com rostos riscados (quadros escurecidos com risco vermelho).
        for (float[] p : new float[][]{{-3.25f, 3.16f}, {9.75f, -3.54f}}) {
            STATIC.add(new RBox(p[0], 1.92f, p[1], 0.7f, 0.09f, 0.05f,
                    0.35f, 0.04f, 0.04f, 0.08f, 0f, 0.6f));
            STATIC.add(new RBox(p[0], 1.92f, p[1], 0.7f, 0.09f, 0.05f,
                    0.35f, 0.04f, 0.04f, 0.08f, 0f, -0.6f));
        }
        // Gerador do galpão (tarefa 0.5.0): bloco de metal, tanque e fio.
        STATIC.add(new RBox(10.15f, 0.42f, 17.1f, 1.05f, 0.84f, 0.62f,
                0.24f, 0.26f, 0.28f, 0.03f, 0.15f, 0f));
        STATIC.add(new RBox(10.15f, 0.95f, 17.1f, 0.72f, 0.24f, 0.44f,
                0.38f, 0.16f, 0.12f, 0.03f, 0.15f, 0f));
        STATIC.add(new RBox(9.72f, 0.72f, 16.82f, 0.2f, 0.2f, 0.08f,
                0.75f, 0.68f, 0.25f, 0.25f, 0.15f, 0f));
        COLLISION.add(new Logic.Box(9.6f, 10.7f, 16.75f, 17.45f));
        // Corrente e cadeado do portão do quintal.
        for (int i = 0; i < 5; i++) {
            STATIC.add(new RBox(-0.3f + i * 0.15f, 1.18f - Math.abs(i - 2) * 0.05f,
                    YARD_MAX_Z - 0.34f, 0.09f, 0.09f, 0.05f,
                    0.45f, 0.46f, 0.5f, 0.12f, i * 0.6f, 0f));
        }
        // Molduras das fotos amaldiçoadas nas paredes.
        for (Spot ph : PHOTO_SPOTS) {
            STATIC.add(new RBox(ph.x, ph.y, ph.z, 0.52f, 0.66f, 0.05f,
                    0.20f, 0.15f, 0.10f, 0.02f, ph.rotY, 0.05f));
        }
        // Quarto selado: tabuas pregadas na porta da despensa (visual).
        for (int i = 0; i < 3; i++) {
            STATIC.add(new RBox(0.9f, 0.75f + i * 0.62f, -3.62f, 1.5f, 0.22f, 0.07f,
                    0.30f, 0.21f, 0.13f, 0f, 0f, (i - 1) * 0.16f));
        }
    }

    /** Ponto da porta entre dois comodos vizinhos (waypoint do monstro). */
    public static float[] doorBetween(int a, int b) {
        float ax = NODES[a][0], az = NODES[a][1];
        float bx = NODES[b][0], bz = NODES[b][1];
        // Casa <-> quintal: porta dos fundos na parede sul (z = MAX_Z).
        if ((az < MAX_Z) != (bz < MAX_Z)) {
            return new float[]{az < MAX_Z ? ax : bx, MAX_Z};
        }
        if (az > MAX_Z) {
            // Galpao: entra/sai pela abertura oeste, no centro dela.
            if (a == 15 || b == 15) return new float[]{6.9f, 15.2f};
            return new float[]{(ax + bx) / 2f, az}; // quintal aberto
        }
        int ra = az < -3.35f ? 0 : az < 3.35f ? 1 : 2;
        int rb = bz < -3.35f ? 0 : bz < 3.35f ? 1 : 2;
        if (ra == rb) {
            // Mesma fileira: porta na divisoria vertical, no centro da fileira.
            float[] cols = {-9.75f, -3.25f, 3.25f, 9.75f};
            int ca = Math.round((ax + 9.75f) / 6.5f);
            int cb = Math.round((bx + 9.75f) / 6.5f);
            float[] rows = {-6.7f, 0f, 6.7f};
            return new float[]{(cols[ca] + cols[cb]) / 2f, rows[ra]};
        }
        float[] rows = {-6.7f, 0f, 6.7f};
        return new float[]{ax, (rows[ra] + rows[rb]) / 2f};
    }

    public static int nearestNode(float x, float z) {
        int best = 0; float bd = Float.MAX_VALUE;
        for (int i = 0; i < NODES.length; i++) {
            float dx = NODES[i][0] - x, dz = NODES[i][1] - z;
            float d = dx * dx + dz * dz;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** BFS no grafo de cômodos. */
    public static List<Integer> path(int from, int to) {
        List<Integer> result = new ArrayList<>();
        if (from == to) { result.add(from); return result; }
        int[] prev = new int[NODES.length];
        java.util.Arrays.fill(prev, -2);
        prev[from] = -1;
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        queue.add(from);
        while (!queue.isEmpty()) {
            int cur = queue.poll();
            if (cur == to) break;
            for (int[] e : EDGES) {
                int nxt = e[0] == cur ? e[1] : (e[1] == cur ? e[0] : -1);
                if (nxt >= 0 && prev[nxt] == -2) { prev[nxt] = cur; queue.add(nxt); }
            }
        }
        if (prev[to] == -2) { result.add(to); return result; }
        java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
        for (int cur = to; cur != -1; cur = prev[cur]) stack.push(cur);
        while (!stack.isEmpty()) result.add(stack.pop());
        return result;
    }
}
