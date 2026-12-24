import com.davi.naofacabarulho.NetPlay;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Testes do multiplayer LAN (NetPlay), JVM pura, sem Android.
 * Loopback real em 127.0.0.1 nas portas padrão, cenários sequenciais com
 * close() entre eles. Imprime PASS/FAIL por caso e sai != 0 se algo falhar.
 *
 * Rodar:
 *   javac -encoding UTF-8 -source 8 -target 8 -d /tmp/nettest \
 *       src/com/davi/naofacabarulho/NetPlay.java test/NetTests.java
 *   java -Dfile.encoding=UTF-8 -cp /tmp/nettest NetTests
 */
public final class NetTests {
    private static int passed, failed, skipped;
    private static boolean tcpBlocked, udpBlocked;
    private static final List<NetPlay> open = new ArrayList<NetPlay>();

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void skip(String name, String reason) {
        skipped++;
        System.out.println("SKIP " + name + " (" + reason + ")");
    }

    /**
     * Alguns sandboxes de CI interceptam connect() TCP e/ou bloqueiam envio
     * UDP mesmo em loopback. Detecta isso antes dos cenários de rede para
     * marcar SKIP explícito em vez de FAIL falso; numa JVM normal (e no
     * aparelho) os cenários rodam inteiros.
     */
    private static void probeNetwork() {
        // TCP: servidor temporário na PORT + cliente cru em 127.0.0.1
        ServerSocket probeServer = null;
        Socket probeClient = null;
        try {
            probeServer = new ServerSocket();
            probeServer.setReuseAddress(true);
            probeServer.bind(new java.net.InetSocketAddress(NetPlay.PORT));
            final ServerSocket srv = probeServer;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        Socket c = srv.accept();
                        c.getOutputStream().write("NFB_PROBE\n".getBytes("UTF-8"));
                        c.getOutputStream().flush();
                        Thread.sleep(200);
                        c.close();
                    } catch (Exception ignored) { }
                }
            });
            t.setDaemon(true);
            t.start();
            probeClient = new Socket();
            probeClient.connect(new java.net.InetSocketAddress("127.0.0.1", NetPlay.PORT), 3000);
            probeClient.setSoTimeout(3000);
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(probeClient.getInputStream(), "UTF-8"));
            tcpBlocked = !"NFB_PROBE".equals(in.readLine());
        } catch (Exception e) {
            tcpBlocked = true;
        } finally {
            if (probeClient != null) try { probeClient.close(); } catch (Exception ignored) { }
            if (probeServer != null) try { probeServer.close(); } catch (Exception ignored) { }
        }
        // UDP: manda um datagrama para si mesmo na DISCOVERY_PORT
        DatagramSocket udp = null;
        try {
            udp = new DatagramSocket(null);
            udp.setReuseAddress(true);
            udp.bind(new java.net.InetSocketAddress(NetPlay.DISCOVERY_PORT));
            udp.setSoTimeout(1500);
            byte[] data = "NFB_PROBE".getBytes("UTF-8");
            udp.send(new DatagramPacket(data, data.length,
                    InetAddress.getByName("127.0.0.1"), NetPlay.DISCOVERY_PORT));
            byte[] buf = new byte[64];
            udp.receive(new DatagramPacket(buf, buf.length));
            udpBlocked = false;
        } catch (Exception e) {
            udpBlocked = true;
        } finally {
            if (udp != null) udp.close();
        }
        if (tcpBlocked) {
            System.out.println("AVISO: connect TCP em loopback bloqueado neste ambiente; "
                    + "cenarios de rede serao SKIP (rode numa JVM normal p/ validar).");
        } else if (udpBlocked) {
            System.out.println("AVISO: UDP bloqueado neste ambiente; "
                    + "discovery/join por codigo serao SKIP.");
        }
        try { Thread.sleep(300); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean near(double a, double b, double tol) {
        return Math.abs(a - b) <= tol;
    }

    // ------------------------------------------------------------- recorder

    private static final class Recorder implements NetPlay.Listener {
        final List<List<NetPlay.PlayerInfo>> lobbies = new ArrayList<List<NetPlay.PlayerInfo>>();
        final List<String> starts = new ArrayList<String>();   // "seed|myId|role|n"
        final List<String> messages = new ArrayList<String>(); // "fromId|type|payload"
        final List<String> errors = new ArrayList<String>();
        final List<String> disconnects = new ArrayList<String>();

        public synchronized void onLobby(List<NetPlay.PlayerInfo> players, String roomCode,
                                         String hostIp, boolean isHost) {
            lobbies.add(players);
        }

        public synchronized void onStart(long seed, int myId, NetPlay.Role myRole,
                                         List<NetPlay.PlayerInfo> players) {
            starts.add(seed + "|" + myId + "|" + myRole + "|" + players.size());
        }

        public synchronized void onMessage(int fromId, String type, String payload) {
            messages.add(fromId + "|" + type + "|" + payload);
        }

        public synchronized void onError(String message) { errors.add(message); }
        public synchronized void onDisconnected(String message) { disconnects.add(message); }

        synchronized List<NetPlay.PlayerInfo> lastLobby() {
            return lobbies.isEmpty() ? null : lobbies.get(lobbies.size() - 1);
        }

        synchronized boolean hasMessage(String expected) { return messages.contains(expected); }
        synchronized int messageCount() { return messages.size(); }
        synchronized int startCount() { return starts.size(); }
        synchronized String lastStart() {
            return starts.isEmpty() ? null : starts.get(starts.size() - 1);
        }
    }

    private static boolean waitFor(String what, long timeoutMs, Callable<Boolean> cond) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (Boolean.TRUE.equals(cond.call())) return true;
            } catch (Exception e) {
                // condição ainda não avaliável: continua esperando
            }
            try { Thread.sleep(20); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        System.out.println("  (timeout esperando: " + what + ")");
        return false;
    }

    private static NetPlay.PlayerInfo find(List<NetPlay.PlayerInfo> players, int id) {
        if (players == null) return null;
        for (NetPlay.PlayerInfo p : players) if (p.id == id) return p;
        return null;
    }

    private static NetPlay track(NetPlay np) {
        open.add(np);
        return np;
    }

    private static void closeAll() {
        for (int i = open.size() - 1; i >= 0; i--) {
            try { open.get(i).close(); } catch (Exception ignored) { }
        }
        open.clear();
    }

    // ------------------------------------------------------------- puros

    private static void pureTests() {
        // encode/decode
        String[] rt = NetPlay.decode(NetPlay.encode("NOISE", "12.5|açúcar|\\fim\nlinha2"));
        check("encode/decode roundtrip com pipes/acentos/barra/newline",
                rt != null && "NOISE".equals(rt[0]) && "12.5|açúcar|\\fim\nlinha2".equals(rt[1]));
        String[] empty = NetPlay.decode(NetPlay.encode("PING", ""));
        check("encode/decode payload vazio", empty != null && "PING".equals(empty[0])
                && "".equals(empty[1]));
        String[] nullPayload = NetPlay.decode(NetPlay.encode("PING", null));
        check("encode payload null vira vazio", nullPayload != null && "".equals(nullPayload[1]));
        check("decode null -> null", NetPlay.decode(null) == null);
        check("decode sem pipe -> null", NetPlay.decode("SEMPIPE") == null);
        check("decode tipo com espaço -> null", NetPlay.decode("TIPO RUIM|x") == null);
        check("decode tipo vazio -> null", NetPlay.decode("|x") == null);
        check("encode sanitiza tipo", "NOISELEVEL|x".equals(NetPlay.encode("NOISE LEVEL", "x")));

        // isRoomCode
        check("isRoomCode 1234", NetPlay.isRoomCode("1234"));
        check("isRoomCode 0000", NetPlay.isRoomCode("0000"));
        check("isRoomCode com trim", NetPlay.isRoomCode(" 1234 "));
        check("isRoomCode 123 nao", !NetPlay.isRoomCode("123"));
        check("isRoomCode 12345 nao", !NetPlay.isRoomCode("12345"));
        check("isRoomCode ab12 nao", !NetPlay.isRoomCode("ab12"));
        check("isRoomCode null nao", !NetPlay.isRoomCode(null));
        check("isRoomCode ip nao", !NetPlay.isRoomCode("192.168.0.10"));

        // noiseIntensity
        check("noise quieto = 0 perto", NetPlay.noiseIntensity(0, 0.5) == 0.0);
        check("noise abaixo do limiar = 0", NetPlay.noiseIntensity(6, 0) == 0.0);
        check("noise perto > longe",
                NetPlay.noiseIntensity(20, 1) > NetPlay.noiseIntensity(20, 10));
        check("noise longe demais = 0", NetPlay.noiseIntensity(20, 100) == 0.0);
        check("noise alto perto > sussurro perto",
                NetPlay.noiseIntensity(20, 1) > NetPlay.noiseIntensity(10, 1));
        check("noise sussurro some antes do grito",
                NetPlay.noiseIntensity(10, 20) == 0.0
                        && NetPlay.noiseIntensity(24, 20) > 0.0);
        double maxNoise = NetPlay.noiseIntensity(40, 0);
        check("noise satura <= 1", maxNoise <= 1.0 && maxNoise > 0.9);
        check("noise NaN = 0", NetPlay.noiseIntensity(Double.NaN, 1) == 0.0);

        // bearingDeg: yaw=0 olha -Z (norte), direita = +X (leste) => +90
        check("bearing frente = 0", near(NetPlay.bearingDeg(0, 0, 0, -5, 0), 0, 0.001));
        check("bearing direita = +90", near(NetPlay.bearingDeg(0, 0, 5, 0, 0), 90, 0.001));
        check("bearing esquerda = -90", near(NetPlay.bearingDeg(0, 0, -5, 0, 0), -90, 0.001));
        check("bearing tras = 180", near(Math.abs(NetPlay.bearingDeg(0, 0, 0, 5, 0)), 180, 0.001));
        // yaw=-PI/2: frente = (-sin(-90), -cos(-90)) = (+1, 0) = leste
        check("bearing virado p/ leste, alvo leste = 0",
                near(NetPlay.bearingDeg(0, 0, 5, 0, -Math.PI / 2), 0, 0.001));
        check("bearing virado p/ leste, alvo norte = -90 (esquerda)",
                near(NetPlay.bearingDeg(0, 0, 0, -5, -Math.PI / 2), -90, 0.001));
        check("bearing mesmo ponto = 0", NetPlay.bearingDeg(3, 3, 3, 3, 1.0) == 0.0);

        // Sonar
        NetPlay.Sonar sonar = new NetPlay.Sonar(10, 3);
        check("sonar cooldown inicial 0", sonar.cooldownLeft(0) == 0.0);
        check("sonar nao revela antes de disparar", !sonar.revealing(0));
        check("sonar dispara", sonar.tryFire(100));
        check("sonar revelando apos disparo", sonar.revealing(101));
        check("sonar nao redispara no cooldown", !sonar.tryFire(105));
        check("sonar para de revelar apos revealSec", !sonar.revealing(103.5));
        check("sonar cooldownLeft no meio", near(sonar.cooldownLeft(104), 6, 0.001));
        check("sonar dispara de novo apos cooldown", sonar.tryFire(110));
        check("sonar cooldownLeft zerado apos disparo+cooldown",
                sonar.cooldownLeft(120) == 0.0);

        // captureCheck
        check("capture perto captura", NetPlay.captureCheck(0.5, false, false, false));
        check("capture no limite captura",
                NetPlay.captureCheck(NetPlay.CAPTURE_RANGE, false, false, false));
        check("capture longe nao", !NetPlay.captureCheck(3, false, false, false));
        check("capture escondido nao", !NetPlay.captureCheck(0.5, true, false, false));
        check("capture escapado nao", !NetPlay.captureCheck(0.5, false, true, false));
        check("capture ja capturado nao", !NetPlay.captureCheck(0.5, false, false, true));

        // winner
        check("winner em andamento = 0", NetPlay.winner(3, 0, 0, 60) == 0);
        check("winner 1 escapou mas resta gente = 0", NetPlay.winner(3, 1, 0, 60) == 0);
        check("winner todos escaparam = 1", NetPlay.winner(3, 3, 0, 60) == 1);
        check("winner todos capturados = 2", NetPlay.winner(3, 0, 3, 60) == 2);
        check("winner resolvidos com 1 escapado = 1", NetPlay.winner(3, 1, 2, 60) == 1);
        check("winner resolvidos sem escapado = 2", NetPlay.winner(2, 0, 2, 60) == 2);
        check("winner tempo acabou ninguem escapou = 2", NetPlay.winner(3, 0, 1, 0) == 2);
        check("winner tempo acabou 1 escapou = 1", NetPlay.winner(3, 1, 1, 0) == 1);
        check("winner total zero = 0", NetPlay.winner(0, 0, 0, 0) == 0);
    }

    // ------------------------------------------------------------- loopback A

    private static void loopbackBasic() throws Exception {
        final Recorder hostRec = new Recorder();
        final Recorder clientRec = new Recorder();
        final NetPlay host = track(NetPlay.host("Host|Teste\nNomeMuitoLongo", hostRec));
        check("host isHost/myId 0", host.isHost() && host.myId() == 0);
        check("host roomCode 4 digitos", NetPlay.isRoomCode(host.roomCode()));
        check("host nome sanitizado (sem pipe/newline, <=16)",
                host.players().size() == 1
                        && host.players().get(0).name.indexOf('|') < 0
                        && host.players().get(0).name.indexOf('\n') < 0
                        && host.players().get(0).name.length() <= 16);
        check("host lobby inicial recebido", waitFor("lobby inicial do host", 3000,
                new Callable<Boolean>() {
                    public Boolean call() {
                        List<NetPlay.PlayerInfo> l = hostRec.lastLobby();
                        return l != null && l.size() == 1;
                    }
                }));

        // descoberta UDP enxerga a sala aberta neste processo (via loopback/LAN)
        final String code = host.roomCode();
        if (udpBlocked) {
            skip("discover encontra a sala pelo codigo", "UDP bloqueado no ambiente");
        } else {
            List<NetPlay.RoomInfo> rooms = NetPlay.discover(1500);
            boolean found = false;
            for (NetPlay.RoomInfo r : rooms) if (code.equals(r.code)) found = true;
            check("discover encontra a sala pelo codigo", found);
        }

        final NetPlay client = track(NetPlay.join("Cliente Um", "127.0.0.1", clientRec));
        check("cliente myId 1, nao host", !client.isHost() && client.myId() == 1);
        check("cliente roomCode igual ao do host", code.equals(client.roomCode()));
        check("lobby com 2 no host", waitFor("lobby 2 host", 5000, new Callable<Boolean>() {
            public Boolean call() {
                List<NetPlay.PlayerInfo> l = hostRec.lastLobby();
                return l != null && l.size() == 2;
            }
        }));
        check("lobby com 2 no cliente", waitFor("lobby 2 cliente", 5000, new Callable<Boolean>() {
            public Boolean call() {
                List<NetPlay.PlayerInfo> l = clientRec.lastLobby();
                return l != null && l.size() == 2 && find(l, 0) != null && find(l, 1) != null;
            }
        }));

        // start sem jogadores suficientes nao se aplica aqui; escolhe monstro
        host.setMonster(1);
        check("setMonster sincroniza no cliente", waitFor("monstro no lobby", 5000,
                new Callable<Boolean>() {
                    public Boolean call() {
                        NetPlay.PlayerInfo p = find(clientRec.lastLobby(), 1);
                        return p != null && p.role == NetPlay.Role.MONSTER;
                    }
                }));

        host.startGame(42L);
        check("onStart host seed/role", waitFor("start host", 5000, new Callable<Boolean>() {
            public Boolean call() { return "42|0|SURVIVOR|2".equals(hostRec.lastStart()); }
        }));
        check("onStart cliente seed/role", waitFor("start cliente", 5000, new Callable<Boolean>() {
            public Boolean call() { return "42|1|MONSTER|2".equals(clientRec.lastStart()); }
        }));

        client.send("NOISE", "12.5|açúcar");
        check("cliente send -> host onMessage (fromId=1, payload intacto)",
                waitFor("msg cliente->host", 5000, new Callable<Boolean>() {
                    public Boolean call() { return hostRec.hasMessage("1|NOISE|12.5|açúcar"); }
                }));
        host.send("STATE", "porta-aberta");
        check("host send -> cliente onMessage (fromId=0)",
                waitFor("msg host->cliente", 5000, new Callable<Boolean>() {
                    public Boolean call() { return clientRec.hasMessage("0|STATE|porta-aberta"); }
                }));

        // cliente sai no meio da partida: fica na lista, connected=false
        client.close();
        check("queda em partida marca connected=false no host",
                waitFor("connected=false", 5000, new Callable<Boolean>() {
                    public Boolean call() {
                        NetPlay.PlayerInfo p = find(hostRec.lastLobby(), 1);
                        return p != null && !p.connected;
                    }
                }));

        host.close();
        host.close(); // idempotente
        check("close idempotente nao quebra", true);
        Thread.sleep(300);

        // sem sala aberta, join por IP falha com IOException clara
        boolean threw = false;
        try {
            NetPlay.join("Sozinho", "127.0.0.1", new Recorder()).close();
        } catch (java.io.IOException e) {
            threw = e.getMessage() != null && e.getMessage().length() > 0;
        }
        check("join sem sala lanca IOException", threw);
    }

    // ------------------------------------------------------------- loopback B

    private static void loopbackRelayReconnect() throws Exception {
        final Recorder hostRec = new Recorder();
        final Recorder aRec = new Recorder();
        final Recorder bRec = new Recorder();
        final NetPlay host = track(NetPlay.host("HostB", hostRec));

        // A entra pelo codigo da sala (descoberta UDP), B pelo IP
        final NetPlay a;
        if (udpBlocked) {
            skip("join por codigo funciona", "UDP bloqueado no ambiente");
            a = track(NetPlay.join("Ana", "127.0.0.1", aRec));
            check("join por IP (substituto do codigo)", a.myId() == 1);
        } else {
            a = track(NetPlay.join("Ana", host.roomCode(), aRec));
            check("join por codigo funciona", a.myId() == 1);
        }
        final NetPlay b = track(NetPlay.join("Beto", "127.0.0.1", bRec));
        check("terceiro jogador id 2", b.myId() == 2);
        check("lobby com 3 jogadores", waitFor("lobby 3", 5000, new Callable<Boolean>() {
            public Boolean call() {
                List<NetPlay.PlayerInfo> l = hostRec.lastLobby();
                return l != null && l.size() == 3;
            }
        }));

        // protocolo errado: socket cru mandando _HELLO com versao 999
        check("handshake protocolo errado rejeitado com erro claro", wrongProtocolRejected());

        host.setMonster(0);
        host.startGame(7L);
        check("start 3 jogadores (host monstro)", waitFor("start B", 5000, new Callable<Boolean>() {
            public Boolean call() {
                return "7|0|MONSTER|3".equals(hostRec.lastStart())
                        && "7|1|SURVIVOR|3".equals(aRec.lastStart())
                        && "7|2|SURVIVOR|3".equals(bRec.lastStart());
            }
        }));

        // A manda, host recebe e relaya: B recebe com fromId original, A nao recebe
        a.send("POS", "1,2");
        check("host recebe POS de A", waitFor("POS no host", 5000, new Callable<Boolean>() {
            public Boolean call() { return hostRec.hasMessage("1|POS|1,2"); }
        }));
        int aMsgsBefore = aRec.messageCount();
        host.relay(1, "POS", "1,2");
        check("relay chega em B com fromId=1", waitFor("relay em B", 5000, new Callable<Boolean>() {
            public Boolean call() { return bRec.hasMessage("1|POS|1,2"); }
        }));
        Thread.sleep(400);
        check("relay nao volta para a origem (A)", aRec.messageCount() == aMsgsBefore);

        // reconexao: derruba o socket de B sem bye (simula Wi-Fi caindo);
        // B deve reconectar sozinho com o mesmo token e receber onStart de novo
        int bStartsBefore = bRec.startCount();
        killClientSocket(b);
        check("B reconecta e recebe onStart com mesma seed/id/role",
                waitFor("reconexao B", 10000, new Callable<Boolean>() {
                    public Boolean call() {
                        return bRec.startCount() > bStartsBefore
                                && "7|2|SURVIVOR|3".equals(bRec.lastStart());
                    }
                }));
        check("host ve B conectado de novo", waitFor("B conectado", 5000, new Callable<Boolean>() {
            public Boolean call() {
                NetPlay.PlayerInfo p = find(hostRec.lastLobby(), 2);
                return p != null && p.connected;
            }
        }));
        b.send("NOISE", "18");
        check("B manda mensagem apos reconectar", waitFor("msg pos-reconexao", 5000,
                new Callable<Boolean>() {
                    public Boolean call() { return hostRec.hasMessage("2|NOISE|18"); }
                }));

        // host encerra: clientes recebem onDisconnected (bye, sem reconectar)
        host.close();
        check("clientes avisados do fim da sala", waitFor("disconnect clientes", 5000,
                new Callable<Boolean>() {
                    public Boolean call() {
                        synchronized (aRec) {
                            synchronized (bRec) {
                                return !aRec.disconnects.isEmpty() && !bRec.disconnects.isEmpty();
                            }
                        }
                    }
                }));
        a.close();
        b.close();
        Thread.sleep(300);
    }

    private static boolean wrongProtocolRejected() {
        Socket socket = null;
        try {
            socket = new Socket("127.0.0.1", NetPlay.PORT);
            socket.setSoTimeout(4000);
            BufferedWriter out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), "UTF-8"));
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "UTF-8"));
            out.write(NetPlay.encode("_HELLO", "999|Invasor|token-x"));
            out.write('\n');
            out.flush();
            String line = in.readLine();
            String[] msg = NetPlay.decode(line);
            return msg != null && "_ERROR".equals(msg[0])
                    && msg[1].contains("protocolo " + NetPlay.PROTOCOL)
                    && msg[1].contains("999");
        } catch (Exception e) {
            System.out.println("  (erro no teste de protocolo: " + e + ")");
            return false;
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) { }
            }
        }
    }

    /** Fecha o socket interno do cliente sem avisar (queda simulada). */
    private static void killClientSocket(NetPlay client) throws Exception {
        Field connField = NetPlay.class.getDeclaredField("clientConn");
        connField.setAccessible(true);
        Object conn = connField.get(client);
        Field socketField = conn.getClass().getDeclaredField("socket");
        socketField.setAccessible(true);
        Socket socket = (Socket) socketField.get(conn);
        socket.close();
    }

    // ------------------------------------------------------------- main

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        try {
            pureTests();
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL excecao nos testes puros: " + t);
            t.printStackTrace(System.out);
        }
        probeNetwork();
        if (tcpBlocked) {
            skip("loopback basico (host+cliente)", "TCP loopback bloqueado no ambiente");
            skip("loopback relay/reconexao (3 jogadores)", "TCP loopback bloqueado no ambiente");
        } else {
            try {
                loopbackBasic();
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL excecao no loopback basico: " + t);
                t.printStackTrace(System.out);
            } finally {
                closeAll();
            }
            try {
                Thread.sleep(300);
                loopbackRelayReconnect();
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL excecao no loopback relay/reconexao: " + t);
                t.printStackTrace(System.out);
            } finally {
                closeAll();
            }
        }
        long elapsed = System.currentTimeMillis() - t0;
        System.out.println("----------------------------------------");
        System.out.println((failed == 0 ? "PASS" : "FAIL") + " NetTests: " + passed
                + " passaram, " + failed + " falharam, " + skipped + " pulados, "
                + elapsed + " ms");
        System.exit(failed == 0 ? 0 : 1);
    }
}
