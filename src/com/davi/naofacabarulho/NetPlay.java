package com.davi.naofacabarulho;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Multiplayer LAN do Não Faça Barulho (0.5.0): 2 a 5 jogadores na mesma Wi-Fi,
 * 1 monstro cego + sobreviventes, host autoritativo leve.
 *
 * <p>Transporte: TCP linha a linha em UTF-8 na {@link #PORT} + descoberta UDP
 * broadcast na {@link #DISCOVERY_PORT}. Só trafegam mensagens de jogo curtas
 * (ex.: volume de barulho em dB relativos) — nunca áudio.</p>
 *
 * <p>Modelo de mensagens de jogo:</p>
 * <ul>
 *   <li>Cliente chama {@link #send}: a mensagem vai só para o host, que recebe
 *       {@link Listener#onMessage} com {@code fromId} = id do cliente. O host
 *       decide o que fazer e, se quiser repassar aos outros, chama
 *       {@link #relay} (exclui a origem). Não há relay automático.</li>
 *   <li>Host chama {@link #send}: broadcast para todos os clientes, que
 *       recebem {@code fromId = 0}. O host NÃO recebe o próprio onMessage —
 *       ele aplica o estado localmente por conta própria. Idem cliente: sem eco.</li>
 * </ul>
 *
 * <p>Threads: todas daemon. Callbacks do {@link Listener} são serializados numa
 * thread própria de despacho (nunca na thread de render/UI, nunca segurando
 * locks internos), na ordem em que os eventos aconteceram. O listener deve
 * postar para a UI e não bloquear por muito tempo. Exceções do listener são
 * engolidas para não matar a rede. {@code send}/{@code relay} nunca bloqueiam:
 * cada conexão tem fila de escrita (512 linhas; se encher, a linha mais antiga
 * é descartada — estado velho de posição/barulho não vale nada).</p>
 *
 * <p>Quedas: no lobby, cliente que cai some da lista. Durante a partida, ele
 * fica na lista com {@code connected=false} (host e demais veem via onLobby) e
 * o cliente tenta reconectar sozinho por ~12 s com o mesmo token de sessão; o
 * host devolve o mesmo id/role e reenvia onStart com a seed guardada. Se não
 * conseguir, o cliente recebe onDisconnected. Host fechando de propósito avisa
 * com um "bye" interno: clientes recebem onDisconnected sem tentar reconectar.
 * O host nunca recebe onDisconnected por queda de cliente (só onLobby).
 * {@link #close()} intencional não dispara onDisconnected no próprio lado.</p>
 *
 * <p>Java 8 puro (java.net/java.io/java.util), sem Android — testável na JVM.</p>
 */
public final class NetPlay {

    public static final int PROTOCOL = 5;
    public static final int PORT = 47831;
    public static final int DISCOVERY_PORT = 47832;
    public static final int MAX_PLAYERS = 5;

    /** Distância máxima (metros) para {@link #captureCheck} considerar captura. */
    public static final double CAPTURE_RANGE = 1.25;

    private static final int MAX_NAME = 16;
    private static final int MAX_LINE = 65536;
    private static final int WRITE_QUEUE = 512;
    private static final int PING_MS = 3000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final long RECONNECT_MS = 12000L;

    public enum Role { MONSTER, SURVIVOR }

    public static final class PlayerInfo {
        public int id;
        public String name;
        public Role role;
        /** true enquanto conectado na sala; false se caiu durante a partida. */
        public boolean ready;
        public boolean connected;

        public PlayerInfo(int id, String name, Role role) {
            this.id = id;
            this.name = name;
            this.role = role == null ? Role.SURVIVOR : role;
            this.ready = false;
            this.connected = true;
        }

        PlayerInfo copy() {
            PlayerInfo p = new PlayerInfo(id, name, role);
            p.ready = ready;
            p.connected = connected;
            return p;
        }

        @Override public String toString() {
            return "PlayerInfo{id=" + id + ", name=" + name + ", role=" + role
                    + ", ready=" + ready + ", connected=" + connected + "}";
        }
    }

    public static final class RoomInfo {
        public String hostName;
        public String ip;
        public String code;
        public int players;

        public RoomInfo() { }

        public RoomInfo(String hostName, String ip, String code, int players) {
            this.hostName = hostName;
            this.ip = ip;
            this.code = code;
            this.players = players;
        }

        @Override public String toString() {
            return "RoomInfo{hostName=" + hostName + ", ip=" + ip
                    + ", code=" + code + ", players=" + players + "}";
        }
    }

    public interface Listener {
        /** Lobby mudou (entrada/saída/queda/escolha de monstro). Lista é cópia. */
        void onLobby(List<PlayerInfo> players, String roomCode, String hostIp, boolean isHost);
        /** Partida começou (ou reconectou: mesmo seed/id/role de novo). */
        void onStart(long seed, int myId, Role myRole, List<PlayerInfo> players);
        /**
         * Mensagem de jogo já sem envelope. No host: veio de um cliente
         * (fromId = id dele). No cliente: veio do host (fromId = 0) ou foi
         * relaiada pelo host (fromId = id original de quem mandou).
         */
        void onMessage(int fromId, String type, String payload);
        void onError(String message);
        /** Só no cliente: host caiu/encerrou e (se em partida) a reconexão falhou. */
        void onDisconnected(String message);
    }

    private static final Listener NO_OP = new Listener() {
        public void onLobby(List<PlayerInfo> p, String c, String ip, boolean h) { }
        public void onStart(long s, int id, Role r, List<PlayerInfo> p) { }
        public void onMessage(int f, String t, String p) { }
        public void onError(String m) { }
        public void onDisconnected(String m) { }
    };

    // ------------------------------------------------------------------ estado

    private final boolean host;
    private final String myName;
    private final Listener listener;
    private final Object lock = new Object();
    private final ArrayList<PlayerInfo> roster = new ArrayList<PlayerInfo>();
    private final HashMap<Integer, Conn> conns = new HashMap<Integer, Conn>(); // host: id -> conexão
    private final HashMap<String, Integer> tokenToId = new HashMap<String, Integer>();
    private final LinkedBlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<Runnable>();
    private final Random random = new Random(System.nanoTime());

    private volatile int myId = -1;
    private volatile String roomCode = "";
    private volatile String hostIp = "";
    private volatile boolean started;
    private volatile long seed;
    private volatile boolean userClosed;
    private volatile boolean dead; // cliente perdeu o host de vez

    private ServerSocket server;
    private DatagramSocket discoverySocket;
    private Conn clientConn;       // cliente: conexão com o host (socket troca na reconexão)
    private String myToken;        // cliente: token de sessão p/ reconexão
    private String connectIp;      // cliente
    private int connectPort;       // cliente
    private Thread callbackThread;
    private Thread acceptThread;
    private Thread discoveryThread;
    private Thread pingThread;
    private Thread clientReaderThread;

    private NetPlay(boolean host, String playerName, Listener l) {
        this.host = host;
        this.myName = sanitizeName(playerName);
        this.listener = l == null ? NO_OP : l;
        callbackThread = new Thread(new Runnable() {
            public void run() { dispatchLoop(); }
        }, "netplay-callbacks");
        callbackThread.setDaemon(true);
        callbackThread.start();
    }

    // ------------------------------------------------------------- criação

    /**
     * Abre a sala: TCP na {@link #PORT}, aceita até {@code MAX_PLAYERS - 1}
     * clientes e responde descoberta UDP com nome/código/qtd. Código de sala:
     * 4 dígitos aleatórios (1000–9999). O host entra como id 0, SURVIVOR até
     * alguém ser escolhido monstro. Dispara onLobby inicial (1 jogador).
     *
     * @throws IOException se a porta TCP estiver ocupada/indisponível. Se só a
     *         descoberta UDP falhar, a sala abre mesmo assim (entrada por IP)
     *         e o listener recebe onError avisando.
     */
    public static NetPlay host(String playerName, Listener l) throws IOException {
        NetPlay np = new NetPlay(true, playerName, l);
        np.myId = 0;
        np.hostIp = localIp();
        np.roomCode = String.valueOf(1000 + np.random.nextInt(9000));
        PlayerInfo me = new PlayerInfo(0, np.myName, Role.SURVIVOR);
        me.ready = true;
        me.connected = true;
        synchronized (np.lock) { np.roster.add(me); }
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(PORT));
            np.server = ss;
        } catch (IOException e) {
            np.userClosed = true;
            np.callbackThread.interrupt();
            throw new IOException("Não consegui abrir a sala na porta " + PORT
                    + " (já existe uma sala aberta neste aparelho?): " + e.getMessage(), e);
        }
        boolean discoveryOk = np.startDiscoveryResponder();
        np.dispatchLobby();
        if (!discoveryOk) {
            np.dispatchError("Descoberta automática indisponível nesta rede; "
                    + "os outros jogadores ainda podem entrar pelo IP " + np.hostIp + ".");
        }
        np.acceptThread = daemon(new Runnable() {
            public void run() { np.acceptLoop(); }
        }, "netplay-accept");
        np.pingThread = daemon(new Runnable() {
            public void run() { np.pingLoop(); }
        }, "netplay-ping");
        return np;
    }

    /**
     * Entra numa sala. {@code ipOrCode} pode ser o IP do host (ex.:
     * "192.168.0.10", opcionalmente "192.168.0.10:47831") ou o código de
     * 4 dígitos da sala — nesse caso descobre o host via broadcast UDP
     * (até ~3 s) e conecta no IP que responder com esse código.
     *
     * @throws IOException com mensagem clara se a sala não for encontrada, a
     *         conexão falhar, a sala estiver cheia/já em partida, ou o
     *         protocolo do host for diferente de {@link #PROTOCOL}.
     */
    public static NetPlay join(String playerName, String ipOrCode, Listener l) throws IOException {
        if (ipOrCode == null || ipOrCode.trim().length() == 0) {
            throw new IOException("Informe o código da sala ou o IP do host.");
        }
        String target = ipOrCode.trim();
        String ip;
        int port = PORT;
        if (isRoomCode(target)) {
            RoomInfo room = discoverUntil(target, 3000);
            if (room == null) {
                throw new IOException("Sala com código " + target + " não encontrada na rede. "
                        + "Confira o código e se vocês estão na mesma Wi-Fi.");
            }
            ip = room.ip;
        } else {
            int colon = target.lastIndexOf(':');
            if (colon > 0 && target.indexOf(':') == colon) {
                String suffix = target.substring(colon + 1);
                try {
                    port = Integer.parseInt(suffix);
                    ip = target.substring(0, colon);
                } catch (NumberFormatException e) {
                    ip = target;
                }
            } else {
                ip = target;
            }
        }
        NetPlay np = new NetPlay(false, playerName, l);
        np.myToken = UUID.randomUUID().toString();
        np.connectIp = ip;
        np.connectPort = port;
        Handshake hs;
        try {
            hs = np.connectAndHandshake(4000);
        } catch (IOException e) {
            np.userClosed = true;
            np.callbackThread.interrupt();
            throw e;
        }
        np.myId = hs.id;
        np.roomCode = hs.code;
        np.hostIp = hs.hostIp;
        np.started = hs.started;
        np.seed = hs.seed;
        Conn conn = np.new Conn(hs.id, np.myToken);
        conn.socket = hs.socket;
        conn.in = hs.in;
        conn.out = hs.out;
        np.clientConn = conn;
        conn.startWriter();
        np.clientReaderThread = daemon(new Runnable() {
            public void run() { np.clientReaderLoop(); }
        }, "netplay-client-reader");
        return np;
    }

    /**
     * Procura salas na rede local via broadcast UDP e coleta as respostas por
     * {@code timeoutMs} (limitado a 100–15000 ms; &le;0 usa 800). Nunca lança
     * exceção: sem rede/sem salas, devolve lista vazia.
     */
    public static List<RoomInfo> discover(int timeoutMs) {
        int t = timeoutMs <= 0 ? 800 : Math.max(100, Math.min(15000, timeoutMs));
        return discoverInternal(t, null);
    }

    private static RoomInfo discoverUntil(String code, int timeoutMs) {
        List<RoomInfo> rooms = discoverInternal(timeoutMs, code);
        for (RoomInfo r : rooms) {
            if (code.equals(r.code)) return r;
        }
        return null;
    }

    private static List<RoomInfo> discoverInternal(int timeoutMs, String wantedCode) {
        LinkedHashMap<String, RoomInfo> found = new LinkedHashMap<String, RoomInfo>();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(200);
            byte[] req = ("NFB_DISCOVER|" + PROTOCOL).getBytes("UTF-8");
            ArrayList<InetAddress> targets = broadcastTargets();
            long deadline = System.currentTimeMillis() + timeoutMs;
            long resendAt = System.currentTimeMillis() + timeoutMs / 2;
            boolean resent = false;
            sendDiscovery(socket, req, targets);
            byte[] buf = new byte[512];
            while (System.currentTimeMillis() < deadline) {
                if (!resent && System.currentTimeMillis() >= resendAt) {
                    sendDiscovery(socket, req, targets);
                    resent = true;
                }
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                String text = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                RoomInfo room = parseDiscoveryResponse(text, packet.getAddress());
                if (room != null) {
                    found.put(room.ip + "|" + room.code, room);
                    if (wantedCode != null && wantedCode.equals(room.code)) break;
                }
            }
        } catch (Exception e) {
            // descobrir é best-effort: devolve o que já achou
        } finally {
            if (socket != null) socket.close();
        }
        ArrayList<RoomInfo> out = new ArrayList<RoomInfo>(found.values());
        Collections.sort(out, new Comparator<RoomInfo>() {
            public int compare(RoomInfo a, RoomInfo b) {
                String an = a.hostName == null ? "" : a.hostName;
                String bn = b.hostName == null ? "" : b.hostName;
                return an.compareToIgnoreCase(bn);
            }
        });
        return out;
    }

    private static void sendDiscovery(DatagramSocket socket, byte[] req, List<InetAddress> targets) {
        for (InetAddress addr : targets) {
            try {
                socket.send(new DatagramPacket(req, req.length, addr, DISCOVERY_PORT));
            } catch (Exception e) {
                // um alvo falhar (ex.: broadcast proibido) não impede os outros
            }
        }
    }

    private static ArrayList<InetAddress> broadcastTargets() {
        LinkedHashMap<String, InetAddress> targets = new LinkedHashMap<String, InetAddress>();
        try {
            InetAddress all = InetAddress.getByName("255.255.255.255");
            targets.put(all.getHostAddress(), all);
            InetAddress loop = InetAddress.getByName("127.0.0.1");
            targets.put(loop.getHostAddress(), loop);
        } catch (Exception e) { /* segue sem */ }
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress b = ia.getBroadcast();
                    if (b != null) targets.put(b.getHostAddress(), b);
                }
            }
        } catch (Exception e) { /* segue sem */ }
        return new ArrayList<InetAddress>(targets.values());
    }

    private static RoomInfo parseDiscoveryResponse(String text, InetAddress from) {
        if (text == null || from == null) return null;
        String[] f = text.trim().split("\\|", -1);
        if (f.length < 6 || !"NFB_ROOM".equals(f[0])) return null;
        if (!isRoomCode(f[3])) return null;
        int players;
        try { players = Integer.parseInt(f[4]); } catch (NumberFormatException e) { players = 0; }
        return new RoomInfo(f[2], from.getHostAddress(), f[3], players);
    }

    // ------------------------------------------------------------- acessores

    public boolean isHost() { return host; }
    public int myId() { return myId; }
    public String roomCode() { return roomCode; }
    public String hostIp() { return hostIp; }

    /** Cópia da lista atual de jogadores (mexer nela não afeta a sala). */
    public List<PlayerInfo> players() {
        synchronized (lock) { return snapshotLocked(); }
    }

    private List<PlayerInfo> snapshotLocked() {
        ArrayList<PlayerInfo> out = new ArrayList<PlayerInfo>(roster.size());
        for (PlayerInfo p : roster) out.add(p.copy());
        return out;
    }

    // ------------------------------------------------------------- lobby/start

    /**
     * Só host, antes do start: marca {@code playerId} como o monstro (todos os
     * outros viram sobreviventes), sincroniza o lobby e avisa todo mundo via
     * onLobby. Id inexistente / cliente chamando / partida já iniciada:
     * não faz nada e avisa onError.
     */
    public void setMonster(int playerId) {
        if (!host) { dispatchError("Só o host escolhe o monstro."); return; }
        synchronized (lock) {
            if (started) {
                dispatchError("A partida já começou; não dá para trocar o monstro.");
                return;
            }
            boolean exists = false;
            for (PlayerInfo p : roster) if (p.id == playerId) exists = true;
            if (!exists) {
                dispatchError("Jogador " + playerId + " não está na sala.");
                return;
            }
            for (PlayerInfo p : roster) {
                p.role = p.id == playerId ? Role.MONSTER : Role.SURVIVOR;
            }
        }
        broadcastLobby();
    }

    /**
     * Só host: começa a partida com a {@code seed} dada (mesma seed = mesma
     * casa/tarefas em todos os aparelhos). Exige &ge;2 jogadores; se nenhum
     * monstro foi escolhido, sorteia um; se houver mais de um (não deveria
     * acontecer pela API), mantém o primeiro. Avisa todos via onStart.
     * Requisitos não atendidos: não começa e avisa onError.
     */
    public void startGame(long seed) {
        if (!host) { dispatchError("Só o host começa a partida."); return; }
        List<PlayerInfo> snapshot;
        Role myRole;
        synchronized (lock) {
            if (started) {
                dispatchError("A partida já começou.");
                return;
            }
            if (roster.size() < 2) {
                dispatchError("Precisa de pelo menos 2 jogadores para começar.");
                return;
            }
            int monsters = 0;
            for (PlayerInfo p : roster) if (p.role == Role.MONSTER) monsters++;
            if (monsters == 0) {
                roster.get(random.nextInt(roster.size())).role = Role.MONSTER;
            } else if (monsters > 1) {
                boolean kept = false;
                for (PlayerInfo p : roster) {
                    if (p.role == Role.MONSTER) {
                        if (kept) p.role = Role.SURVIVOR;
                        kept = true;
                    }
                }
            }
            this.seed = seed;
            this.started = true;
            snapshot = snapshotLocked();
            myRole = roleOfLocked(myId);
        }
        String line = encode("_START", seed + "|" + entriesPayload(snapshot));
        for (Conn c : connSnapshot()) c.enqueue(line);
        dispatchStart(seed, myId, myRole, snapshot);
    }

    private Role roleOfLocked(int id) {
        for (PlayerInfo p : roster) if (p.id == id) return p.role;
        return Role.SURVIVOR;
    }

    // ------------------------------------------------------------- mensagens

    /**
     * Mensagem de jogo. Cliente: vai para o host. Host: broadcast para todos
     * os clientes. {@code type} sem espaços/pipe (caracteres inválidos são
     * removidos; máx. 32), {@code payload} livre (pipes/acentos/quebras de
     * linha são escapados por dentro; null vira ""). Nunca bloqueia; se a
     * conexão já caiu/fechou, descarta em silêncio.
     */
    public void send(String type, String payload) {
        if (userClosed || dead) return;
        String cleanType = sanitizeType(type);
        if (cleanType.length() == 0) return;
        String inner = encode(cleanType, payload == null ? "" : payload);
        if (host) {
            String line = encode("_MSG", "0|" + inner);
            for (Conn c : connSnapshot()) c.enqueue(line);
        } else if (clientConn != null) {
            clientConn.enqueue(encode("_MSG", inner));
        }
    }

    /**
     * Só host: repassa a mensagem de {@code fromId} para os outros clientes,
     * excluindo a origem; quem recebe vê onMessage com o fromId original.
     * Chamado num cliente, é ignorado em silêncio (caminho quente).
     */
    public void relay(int fromId, String type, String payload) {
        if (!host || userClosed) return;
        String cleanType = sanitizeType(type);
        if (cleanType.length() == 0) return;
        String inner = encode(cleanType, payload == null ? "" : payload);
        String line = encode("_MSG", fromId + "|" + inner);
        for (Conn c : connSnapshot()) {
            if (c.playerId != fromId) c.enqueue(line);
        }
    }

    private List<Conn> connSnapshot() {
        synchronized (lock) { return new ArrayList<Conn>(conns.values()); }
    }

    /**
     * Fecha tudo (idempotente): avisa o outro lado ("bye"), libera portas e
     * encerra as threads. Host fechando faz os clientes receberem
     * onDisconnected sem tentar reconectar. Não dispara onDisconnected local.
     */
    public void close() {
        synchronized (lock) {
            if (userClosed) return;
            userClosed = true;
        }
        ArrayList<Conn> all = new ArrayList<Conn>(connSnapshot());
        if (clientConn != null) all.add(clientConn);
        String bye = encode("_BYE", "");
        boolean anyLive = false;
        for (Conn c : all) {
            if (c.out != null) { c.enqueue(bye); anyLive = true; }
        }
        if (anyLive) {
            // espera curta o bye sair da fila (normalmente poucos ms)
            long deadline = System.currentTimeMillis() + 150;
            while (System.currentTimeMillis() < deadline) {
                boolean pending = false;
                for (Conn c : all) if (c.out != null && !c.queue.isEmpty()) pending = true;
                if (!pending) break;
                try { Thread.sleep(5); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (server != null) { try { server.close(); } catch (IOException e) { } }
        if (discoverySocket != null) discoverySocket.close();
        for (Conn c : all) c.shutdown();
        interruptQuietly(acceptThread);
        interruptQuietly(discoveryThread);
        interruptQuietly(pingThread);
        interruptQuietly(clientReaderThread);
        interruptQuietly(callbackThread);
    }

    private static void interruptQuietly(Thread t) {
        if (t != null && t != Thread.currentThread()) t.interrupt();
    }

    // ------------------------------------------------------------- host: rede

    private boolean startDiscoveryResponder() {
        try {
            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.setBroadcast(true);
            ds.bind(new java.net.InetSocketAddress(DISCOVERY_PORT));
            discoverySocket = ds;
        } catch (Exception e) {
            return false;
        }
        discoveryThread = daemon(new Runnable() {
            public void run() { discoveryLoop(); }
        }, "netplay-discovery");
        return true;
    }

    private void discoveryLoop() {
        byte[] buf = new byte[512];
        while (!userClosed) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try {
                discoverySocket.receive(packet);
            } catch (IOException e) {
                if (userClosed) return;
                continue;
            }
            try {
                String text = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                if (!text.startsWith("NFB_DISCOVER")) continue;
                int count;
                synchronized (lock) { count = roster.size(); }
                String resp = "NFB_ROOM|" + PROTOCOL + "|" + myName + "|" + roomCode
                        + "|" + count + "|" + PORT;
                byte[] bytes = resp.getBytes("UTF-8");
                discoverySocket.send(new DatagramPacket(bytes, bytes.length,
                        packet.getAddress(), packet.getPort()));
            } catch (Exception e) {
                // pacote estranho na rede: ignora
            }
        }
    }

    private void acceptLoop() {
        while (!userClosed) {
            final Socket socket;
            try {
                socket = server.accept();
            } catch (IOException e) {
                if (userClosed) return;
                dispatchError("Erro ao aceitar conexão: " + e.getMessage());
                try { Thread.sleep(200); } catch (InterruptedException ie) { return; }
                continue;
            }
            daemon(new Runnable() {
                public void run() { hostHandshake(socket); }
            }, "netplay-handshake");
        }
    }

    private void pingLoop() {
        String ping = encode("_PING", "");
        while (!userClosed) {
            try { Thread.sleep(PING_MS); } catch (InterruptedException e) { return; }
            for (Conn c : connSnapshot()) c.enqueue(ping);
        }
    }

    private void hostHandshake(Socket socket) {
        BufferedReader in = null;
        BufferedWriter out = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(5000);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"));
            String line = in.readLine();
            String[] hello = decode(line);
            if (hello == null || !"_HELLO".equals(hello[0])) {
                writeLineDirect(out, encode("_ERROR",
                        "Handshake inválido: esperava um cliente do Não Faça Barulho."));
                socket.close();
                return;
            }
            String[] f = hello[1].split("\\|", -1);
            int clientProtocol = -1;
            try { clientProtocol = Integer.parseInt(f[0]); } catch (Exception e) { }
            if (clientProtocol != PROTOCOL) {
                writeLineDirect(out, encode("_ERROR",
                        "Versão incompatível: a sala usa o protocolo " + PROTOCOL
                                + " e você usa o " + (clientProtocol < 0 ? "?" : String.valueOf(clientProtocol))
                                + ". Atualizem o jogo para a mesma versão."));
                socket.close();
                return;
            }
            String name = sanitizeName(f.length > 1 ? f[1] : "");
            String token = f.length > 2 ? f[2] : "";

            Conn conn;
            Conn replaced = null;
            boolean gameStarted;
            long gameSeed;
            synchronized (lock) {
                Integer existing = token.length() == 0 ? null : tokenToId.get(token);
                int id;
                if (existing != null && findLocked(existing.intValue()) != null) {
                    id = existing.intValue(); // reconexão: mesmo id/role/nome
                } else if (started) {
                    writeLineDirect(out, encode("_ERROR",
                            "A partida já começou nesta sala; espere a próxima."));
                    socket.close();
                    return;
                } else if (roster.size() >= MAX_PLAYERS) {
                    writeLineDirect(out, encode("_ERROR",
                            "Sala cheia (máximo de " + MAX_PLAYERS + " jogadores)."));
                    socket.close();
                    return;
                } else {
                    id = smallestFreeIdLocked();
                    PlayerInfo p = new PlayerInfo(id, name, Role.SURVIVOR);
                    roster.add(p);
                    Collections.sort(roster, new Comparator<PlayerInfo>() {
                        public int compare(PlayerInfo a, PlayerInfo b) { return a.id - b.id; }
                    });
                    if (token.length() > 0) tokenToId.put(token, Integer.valueOf(id));
                }
                PlayerInfo player = findLocked(id);
                player.connected = true;
                player.ready = true;
                conn = new Conn(id, token);
                conn.socket = socket;
                conn.in = in;
                conn.out = out;
                replaced = conns.put(Integer.valueOf(id), conn);
                gameStarted = started;
                gameSeed = seed;
            }
            if (replaced != null && replaced != conn) replaced.shutdown();
            socket.setSoTimeout(READ_TIMEOUT_MS);
            conn.startWriter();
            final Conn finalConn = conn;
            daemon(new Runnable() {
                public void run() { hostReaderLoop(finalConn); }
            }, "netplay-host-reader-" + conn.playerId);
            conn.enqueue(encode("_WELCOME", conn.playerId + "|" + roomCode + "|" + hostIp
                    + "|" + (gameStarted ? "1" : "0") + "|" + gameSeed));
            broadcastLobby();
            if (gameStarted) {
                // reconectou no meio da partida: reenvia o start com a seed guardada
                List<PlayerInfo> snapshot;
                synchronized (lock) { snapshot = snapshotLocked(); }
                conn.enqueue(encode("_START", gameSeed + "|" + entriesPayload(snapshot)));
            }
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private PlayerInfo findLocked(int id) {
        for (PlayerInfo p : roster) if (p.id == id) return p;
        return null;
    }

    private int smallestFreeIdLocked() {
        for (int id = 1; id < MAX_PLAYERS + 4; id++) {
            if (findLocked(id) == null) return id;
        }
        return MAX_PLAYERS;
    }

    private void hostReaderLoop(Conn conn) {
        try {
            String line;
            while (!userClosed && conn.open && (line = conn.in.readLine()) != null) {
                if (line.length() > MAX_LINE) continue;
                String[] msg = decode(line);
                if (msg == null) continue;
                if ("_PONG".equals(msg[0])) {
                    continue;
                } else if ("_BYE".equals(msg[0])) {
                    break;
                } else if ("_MSG".equals(msg[0])) {
                    String[] inner = decode(msg[1]);
                    if (inner != null) dispatchMessage(conn.playerId, inner[0], inner[1]);
                }
                // tipos internos desconhecidos: ignora (compat. futura)
            }
        } catch (IOException e) {
            // queda/timeout de leitura: trata como desconexão abaixo
        } finally {
            handleHostDisconnect(conn);
        }
    }

    private void handleHostDisconnect(Conn conn) {
        boolean changed = false;
        synchronized (lock) {
            if (conns.get(Integer.valueOf(conn.playerId)) != conn) {
                conn.shutdown(); // conexão já substituída por reconexão
                return;
            }
            conns.remove(Integer.valueOf(conn.playerId));
            PlayerInfo p = findLocked(conn.playerId);
            if (p != null) {
                if (!started) {
                    roster.remove(p);
                    if (conn.token != null && conn.token.length() > 0
                            && Integer.valueOf(conn.playerId).equals(tokenToId.get(conn.token))) {
                        tokenToId.remove(conn.token);
                    }
                } else {
                    p.connected = false;
                    p.ready = false;
                }
                changed = true;
            }
        }
        conn.shutdown();
        if (changed && !userClosed) broadcastLobby();
    }

    // ------------------------------------------------------------- cliente: rede

    private static final class Handshake {
        Socket socket;
        BufferedReader in;
        BufferedWriter out;
        int id;
        String code;
        String hostIp;
        boolean started;
        long seed;
    }

    private Handshake connectAndHandshake(int connectTimeoutMs) throws IOException {
        Socket socket = new Socket();
        try {
            socket.setTcpNoDelay(true);
            socket.connect(new java.net.InetSocketAddress(connectIp, connectPort), connectTimeoutMs);
            socket.setSoTimeout(5000);
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "UTF-8"));
            BufferedWriter out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), "UTF-8"));
            writeLineDirect(out, encode("_HELLO", PROTOCOL + "|" + myName + "|" + myToken));
            String line = in.readLine();
            if (line == null) {
                throw new IOException("O host fechou a conexão durante a entrada na sala.");
            }
            String[] msg = decode(line);
            if (msg != null && "_ERROR".equals(msg[0])) {
                throw new IOException(msg[1]);
            }
            if (msg == null || !"_WELCOME".equals(msg[0])) {
                throw new IOException("Resposta inesperada do host ao entrar na sala.");
            }
            String[] f = msg[1].split("\\|", -1);
            Handshake hs = new Handshake();
            hs.socket = socket;
            hs.in = in;
            hs.out = out;
            try {
                hs.id = Integer.parseInt(f[0]);
                hs.code = f.length > 1 ? f[1] : "";
                hs.hostIp = f.length > 2 ? f[2] : connectIp;
                hs.started = f.length > 3 && "1".equals(f[3]);
                hs.seed = f.length > 4 ? Long.parseLong(f[4]) : 0L;
            } catch (NumberFormatException e) {
                throw new IOException("Resposta inválida do host ao entrar na sala.");
            }
            socket.setSoTimeout(READ_TIMEOUT_MS);
            return hs;
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) { }
            if (e instanceof java.net.ConnectException
                    || e instanceof SocketTimeoutException
                    || e instanceof java.net.UnknownHostException) {
                throw new IOException("Não consegui conectar em " + connectIp + ":" + connectPort
                        + ". Confira se a sala está aberta e vocês estão na mesma Wi-Fi. ("
                        + e.getMessage() + ")", e);
            }
            throw e;
        }
    }

    private void clientReaderLoop() {
        while (!userClosed) {
            boolean bye = false;
            try {
                String line;
                while (!userClosed && (line = clientConn.in.readLine()) != null) {
                    if (line.length() > MAX_LINE) continue;
                    if (handleClientLine(line)) { bye = true; break; }
                }
            } catch (IOException e) {
                // queda/timeout: decide abaixo
            } catch (NullPointerException e) {
                // streams trocados durante reconexão/fechamento
            }
            if (userClosed) return;
            if (bye) {
                dead = true;
                dispatchDisconnected("O host encerrou a sala.");
                clientConn.shutdown();
                return;
            }
            if (!started) {
                dead = true;
                dispatchDisconnected("Conexão com o host perdida.");
                clientConn.shutdown();
                return;
            }
            // caiu no meio da partida: tenta reconectar com o mesmo token
            dispatchError("Conexão caiu. Tentando reconectar...");
            clientConn.out = null;
            clientConn.in = null;
            clientConn.closeSocketOnly();
            long deadline = System.currentTimeMillis() + RECONNECT_MS;
            boolean ok = false;
            while (!userClosed && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(700); } catch (InterruptedException e) {
                    if (userClosed) return;
                }
                if (userClosed) return;
                try {
                    Handshake hs = connectAndHandshake(2000);
                    clientConn.queue.clear(); // descarta estado velho acumulado
                    clientConn.socket = hs.socket;
                    clientConn.in = hs.in;
                    clientConn.out = hs.out;
                    myId = hs.id;
                    roomCode = hs.code;
                    hostIp = hs.hostIp;
                    ok = true;
                    break;
                } catch (IOException e) {
                    String m = e.getMessage() == null ? "" : e.getMessage();
                    if (m.contains("já começou") || m.contains("incompatível")
                            || m.contains("cheia")) {
                        break; // erro definitivo: não adianta insistir
                    }
                }
            }
            if (userClosed) return;
            if (!ok) {
                dead = true;
                dispatchDisconnected("Não foi possível reconectar à sala.");
                clientConn.shutdown();
                return;
            }
            // reconectou: o host reenvia lobby + start; volta a ler
        }
    }

    /** @return true se foi um _BYE do host. */
    private boolean handleClientLine(String line) {
        String[] msg = decode(line);
        if (msg == null) return false;
        String type = msg[0];
        String payload = msg[1];
        if ("_PING".equals(type)) {
            clientConn.enqueue(encode("_PONG", ""));
        } else if ("_BYE".equals(type)) {
            return true;
        } else if ("_ERROR".equals(type)) {
            dispatchError(payload);
        } else if ("_LOBBY".equals(type)) {
            String[] f = payload.split("\\|", 3);
            if (f.length == 3) {
                roomCode = f[0];
                hostIp = f[1];
                List<PlayerInfo> players = parseEntries(f[2]);
                if (players != null) {
                    synchronized (lock) {
                        roster.clear();
                        roster.addAll(players);
                    }
                    dispatchLobby();
                }
            }
        } else if ("_START".equals(type)) {
            int sep = payload.indexOf('|');
            if (sep > 0) {
                try {
                    long gameSeed = Long.parseLong(payload.substring(0, sep));
                    List<PlayerInfo> players = parseEntries(payload.substring(sep + 1));
                    if (players != null) {
                        seed = gameSeed;
                        started = true;
                        Role myRole = Role.SURVIVOR;
                        synchronized (lock) {
                            roster.clear();
                            roster.addAll(players);
                            myRole = roleOfLocked(myId);
                        }
                        dispatchStart(gameSeed, myId, myRole, copyOf(players));
                    }
                } catch (NumberFormatException e) {
                    // start malformado: ignora
                }
            }
        } else if ("_MSG".equals(type)) {
            int sep = payload.indexOf('|');
            if (sep > 0) {
                try {
                    int fromId = Integer.parseInt(payload.substring(0, sep));
                    String[] inner = decode(payload.substring(sep + 1));
                    if (inner != null) dispatchMessage(fromId, inner[0], inner[1]);
                } catch (NumberFormatException e) {
                    // mensagem malformada: ignora
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------- lobby wire

    private void broadcastLobby() {
        List<PlayerInfo> snapshot;
        synchronized (lock) { snapshot = snapshotLocked(); }
        String line = encode("_LOBBY", roomCode + "|" + hostIp + "|" + entriesPayload(snapshot));
        for (Conn c : connSnapshot()) c.enqueue(line);
        if (host) dispatchLobbyWith(snapshot);
    }

    private static String entriesPayload(List<PlayerInfo> players) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < players.size(); i++) {
            PlayerInfo p = players.get(i);
            if (i > 0) sb.append(';');
            sb.append(p.id).append(',')
              .append(p.name).append(',')
              .append(p.role.name()).append(',')
              .append(p.ready ? '1' : '0').append(',')
              .append(p.connected ? '1' : '0');
        }
        return sb.toString();
    }

    private static List<PlayerInfo> parseEntries(String text) {
        ArrayList<PlayerInfo> out = new ArrayList<PlayerInfo>();
        if (text == null || text.length() == 0) return out;
        String[] entries = text.split(";", -1);
        for (String entry : entries) {
            String[] f = entry.split(",", -1);
            if (f.length < 5) return null;
            try {
                PlayerInfo p = new PlayerInfo(Integer.parseInt(f[0]), f[1],
                        "MONSTER".equals(f[2]) ? Role.MONSTER : Role.SURVIVOR);
                p.ready = "1".equals(f[3]);
                p.connected = "1".equals(f[4]);
                out.add(p);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    private static List<PlayerInfo> copyOf(List<PlayerInfo> players) {
        ArrayList<PlayerInfo> out = new ArrayList<PlayerInfo>(players.size());
        for (PlayerInfo p : players) out.add(p.copy());
        return out;
    }

    // ------------------------------------------------------------- callbacks

    private void dispatchLoop() {
        while (true) {
            Runnable r;
            try {
                r = callbacks.take();
            } catch (InterruptedException e) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                // listener com bug não pode matar a rede
            }
            if (userClosed && callbacks.isEmpty()) return;
        }
    }

    private void dispatch(Runnable r) {
        if (!userClosed) callbacks.offer(r);
    }

    private void dispatchLobby() {
        final List<PlayerInfo> snapshot = players();
        dispatchLobbyWith(snapshot);
    }

    private void dispatchLobbyWith(final List<PlayerInfo> snapshot) {
        final String code = roomCode;
        final String ip = hostIp;
        final boolean isHost = host;
        dispatch(new Runnable() {
            public void run() { listener.onLobby(snapshot, code, ip, isHost); }
        });
    }

    private void dispatchStart(final long gameSeed, final int id, final Role role,
                               final List<PlayerInfo> snapshot) {
        dispatch(new Runnable() {
            public void run() { listener.onStart(gameSeed, id, role, snapshot); }
        });
    }

    private void dispatchMessage(final int fromId, final String type, final String payload) {
        dispatch(new Runnable() {
            public void run() { listener.onMessage(fromId, type, payload); }
        });
    }

    private void dispatchError(final String message) {
        dispatch(new Runnable() {
            public void run() { listener.onError(message); }
        });
    }

    private void dispatchDisconnected(final String message) {
        // mesmo se close() vier logo depois, este aviso já entrou na fila;
        // mas se o usuário já fechou, dispatch() descarta.
        dispatch(new Runnable() {
            public void run() { listener.onDisconnected(message); }
        });
    }

    // ------------------------------------------------------------- conexão

    private final class Conn {
        final int playerId;
        final String token;
        final LinkedBlockingQueue<String> queue =
                new LinkedBlockingQueue<String>(WRITE_QUEUE);
        final Object writeLock = new Object();
        volatile Socket socket;
        volatile BufferedReader in;
        volatile BufferedWriter out;
        volatile boolean open = true;
        Thread writerThread;

        Conn(int playerId, String token) {
            this.playerId = playerId;
            this.token = token;
        }

        void startWriter() {
            writerThread = daemon(new Runnable() {
                public void run() { writerLoop(); }
            }, "netplay-writer-" + playerId);
        }

        void enqueue(String line) {
            if (!open || line == null) return;
            if (!queue.offer(line)) {
                queue.poll(); // descarta a mais antiga (estado velho)
                queue.offer(line);
            }
        }

        private void writerLoop() {
            while (open) {
                String line;
                try {
                    line = queue.poll(200, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    if (!open) return;
                    continue;
                }
                if (line == null) continue;
                while (open) {
                    BufferedWriter o = out;
                    if (o == null) {
                        // cliente reconectando: segura a linha até voltar
                        try { Thread.sleep(100); } catch (InterruptedException e) {
                            if (!open) return;
                        }
                        continue;
                    }
                    try {
                        synchronized (writeLock) {
                            if (out != o) continue; // trocou no meio: tenta de novo
                            o.write(line);
                            o.write('\n');
                            o.flush();
                        }
                        break;
                    } catch (IOException e) {
                        closeSocketOnly(); // acorda o reader p/ tratar a queda
                        break; // descarta esta linha
                    }
                }
            }
        }

        void closeSocketOnly() {
            Socket s = socket;
            if (s != null) {
                try { s.close(); } catch (IOException ignored) { }
            }
        }

        void shutdown() {
            open = false;
            closeSocketOnly();
            Thread w = writerThread;
            if (w != null && w != Thread.currentThread()) w.interrupt();
        }
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void writeLineDirect(BufferedWriter out, String line) throws IOException {
        out.write(line);
        out.write('\n');
        out.flush();
    }

    private static String localIp() {
        String best = null;
        int bestScore = Integer.MAX_VALUE;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    int score;
                    if (ip.startsWith("192.168.")) score = 0;
                    else if (ip.startsWith("10.")) score = 1;
                    else if (ip.startsWith("172.")) score = 2;
                    else if (addr.isSiteLocalAddress()) score = 3;
                    else score = 4;
                    if (score < bestScore) {
                        bestScore = score;
                        best = ip;
                    }
                }
            }
        } catch (Exception e) {
            // sem rede enumerável: cai no loopback abaixo
        }
        return best == null ? "127.0.0.1" : best;
    }

    // ------------------------------------------------------------- helpers puros

    /**
     * Codifica uma mensagem numa linha: {@code TYPE|payload-escapado}.
     * O tipo é sanitizado (só letras/dígitos/{@code _-.}, máx. 32; vazio vira
     * "MSG"). No payload, {@code \}, {@code |}, quebra de linha e CR são
     * escapados, então pipes/acentos/quebras sobrevivem ao roundtrip.
     * Payload null vira "".
     */
    public static String encode(String type, String payload) {
        String cleanType = sanitizeType(type);
        if (cleanType.length() == 0) cleanType = "MSG";
        String p = payload == null ? "" : payload;
        StringBuilder sb = new StringBuilder(cleanType.length() + p.length() + 8);
        sb.append(cleanType).append('|');
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '|') sb.append("\\|");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else sb.append(c);
        }
        return sb.toString();
    }

    /**
     * Decodifica uma linha de {@link #encode}: devolve {@code {type, payload}}
     * ou null se a linha for inválida (null, sem '|', tipo vazio ou com
     * caracteres fora de letras/dígitos/{@code _-.}).
     */
    public static String[] decode(String line) {
        if (line == null) return null;
        int sep = line.indexOf('|');
        if (sep <= 0) return null;
        String type = line.substring(0, sep);
        if (!type.equals(sanitizeType(type))) return null;
        String raw = line.substring(sep + 1);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char n = raw.charAt(++i);
                if (n == 'n') sb.append('\n');
                else if (n == 'r') sb.append('\r');
                else sb.append(n); // \| \\ e qualquer outro: o próprio caractere
            } else {
                sb.append(c);
            }
        }
        return new String[]{type, sb.toString()};
    }

    /** true se {@code s} (após trim) for exatamente 4 dígitos. */
    public static boolean isRoomCode(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() != 4) return false;
        for (int i = 0; i < 4; i++) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static String sanitizeName(String name) {
        if (name == null) return "Jogador";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < MAX_NAME; i++) {
            char c = name.charAt(i);
            if (c == '|' || c == ',' || c == ';' || c < 0x20 || c == 0x7F) continue;
            sb.append(c);
        }
        String out = sb.toString().trim();
        return out.length() == 0 ? "Jogador" : out;
    }

    private static String sanitizeType(String type) {
        if (type == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < type.length() && sb.length() < 32; i++) {
            char c = type.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------- lógica pura

    /**
     * Intensidade do barulho que o monstro "ouve": 0..1.
     * {@code relDb} = dB acima do ruído de fundo (mesma escala do Logic:
     * silêncio ok até ~8, sussurro ~10, barulho alto ~20). Abaixo de 6 dB é
     * silêncio (0 em qualquer distância). O volume normalizado é
     * {@code sqrt((relDb-6)/18)} (satura em 24 dB) e o alcance cresce com o
     * volume: {@code 6 + 26*volume} metros (sussurro ~12 m, grito ~32 m),
     * com atenuação linear até zerar no limite do alcance.
     */
    public static double noiseIntensity(double relDb, double distance) {
        if (Double.isNaN(relDb) || Double.isNaN(distance)) return 0.0;
        double v = (relDb - 6.0) / 18.0;
        if (v <= 0.0) return 0.0;
        if (v > 1.0) v = 1.0;
        double volume = Math.sqrt(v);
        double range = 6.0 + 26.0 * volume;
        double d = distance < 0.0 ? 0.0 : distance;
        if (d >= range) return 0.0;
        return volume * (1.0 - d / range);
    }

    /**
     * Direção do alvo relativa a quem ouve, em graus -180..180:
     * 0 = bem na frente, <b>+90 = à direita</b>, -90 = à esquerda,
     * ±180 = atrás. A frente do jogador é {@code (-sin(yaw), -cos(yaw))}
     * em (x, z) — ou seja, yaw=0 olha para -Z e a direita é +X.
     * Alvo na mesma posição devolve 0.
     */
    public static double bearingDeg(double fromX, double fromZ,
                                    double toX, double toZ, double facingYaw) {
        double dx = toX - fromX;
        double dz = toZ - fromZ;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-9 || Double.isNaN(len) || Double.isNaN(facingYaw)) return 0.0;
        dx /= len;
        dz /= len;
        double fx = -Math.sin(facingYaw);
        double fz = -Math.cos(facingYaw);
        double rx = -fz; // direita = frente girada para o lado de +X quando yaw=0
        double rz = fx;
        double forwardDot = dx * fx + dz * fz;
        double rightDot = dx * rx + dz * rz;
        double deg = Math.toDegrees(Math.atan2(rightDot, forwardDot));
        if (deg <= -180.0) deg += 360.0;
        if (deg > 180.0) deg -= 360.0;
        return deg;
    }

    /**
     * Sonar do monstro: dispara, revela por {@code revealSec} e só pode
     * disparar de novo após {@code cooldownSec} do disparo. Tempos são
     * segundos monotônicos de quem chama (ex.: tempo da partida).
     */
    public static final class Sonar {
        private final double cooldownSec;
        private final double revealSec;
        private double lastFire = Double.NaN;

        public Sonar(double cooldownSec, double revealSec) {
            this.cooldownSec = Math.max(0.0, cooldownSec);
            this.revealSec = Math.max(0.0, revealSec);
        }

        /** Tenta disparar em {@code nowSec}; true se disparou. */
        public synchronized boolean tryFire(double nowSec) {
            if (!Double.isNaN(lastFire) && nowSec < lastFire + cooldownSec) {
                return false;
            }
            lastFire = nowSec;
            return true;
        }

        /** true enquanto o eco do último disparo ainda revela posições. */
        public synchronized boolean revealing(double nowSec) {
            return !Double.isNaN(lastFire)
                    && nowSec >= lastFire
                    && nowSec < lastFire + revealSec;
        }

        /** Segundos até poder disparar de novo (0 = pronto). */
        public synchronized double cooldownLeft(double nowSec) {
            if (Double.isNaN(lastFire)) return 0.0;
            return Math.max(0.0, lastFire + cooldownSec - nowSec);
        }
    }

    /**
     * O monstro capturou? Só se estiver a até {@link #CAPTURE_RANGE} m e o
     * sobrevivente não estiver escondido, já escapado ou já capturado.
     */
    public static boolean captureCheck(double dist, boolean hidden,
                                       boolean escaped, boolean captured) {
        if (hidden || escaped || captured) return false;
        if (Double.isNaN(dist) || dist < 0.0) return false;
        return dist <= CAPTURE_RANGE;
    }

    /**
     * Quem venceu: 0 = ninguém ainda, 1 = sobreviventes, 2 = monstro.
     * Regras, nesta ordem:
     * <ul>
     *   <li>todos os sobreviventes escaparam → sobreviventes;</li>
     *   <li>todos capturados → monstro;</li>
     *   <li>todos resolvidos (escapados + capturados = total) com pelo menos
     *       1 escapado → sobreviventes (alguém saiu vivo); sem nenhum
     *       escapado → monstro;</li>
     *   <li>tempo acabou ({@code timeLeftSec <= 0}) → sobreviventes se pelo
     *       menos 1 escapou, senão monstro;</li>
     *   <li>caso contrário → 0 (partida continua, mesmo já havendo escapado).</li>
     * </ul>
     */
    public static int winner(int survivorsTotal, int escaped, int captured,
                             double timeLeftSec) {
        if (survivorsTotal <= 0) return 0;
        int esc = Math.max(0, Math.min(escaped, survivorsTotal));
        int cap = Math.max(0, Math.min(captured, survivorsTotal));
        if (esc >= survivorsTotal) return 1;
        if (cap >= survivorsTotal) return 2;
        if (esc + cap >= survivorsTotal) return esc > 0 ? 1 : 2;
        if (timeLeftSec <= 0.0) return esc > 0 ? 1 : 2;
        return 0;
    }
}
