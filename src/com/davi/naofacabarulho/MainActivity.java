package com.davi.naofacabarulho;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;

/**
 * Menu profissional (0.5.1, corrigido na 0.5.2): sem capa gerada — a
 * cena 3D real do jogo ao fundo, com o monstro do gameplay em
 * destaque, título inteiro em tipografia sóbria (layout calculado
 * por MenuLayout a partir da tela real, sem quebrar palavra), som
 * macabro em loop e só dois botões (JOGAR e CRÉDITOS) + engrenagem
 * de configurações. Modos ficam atrás de JOGAR; todo o resto, nas
 * configurações. Navegação descrita em MenuNav (testável).
 */
public final class MainActivity extends Activity implements GameView.Listener,
        HudView.Callback, NetPlay.Listener {
    private GameView game;
    private HudView hud;
    private View menuPanel, endPanel;
    private LinearLayout mainCol, modesCol, trainCol, optionsCol, howCol, creditsCol, mpCol;
    private View gearBtn, subPanel;
    private MenuNav.Screen currentScreen = MenuNav.Screen.MAIN;
    private TextView mpStatus, lobbyText;
    private EditText nameInput, roomInput;
    private Button startMpBtn, monsterBtn;
    private NetPlay net;
    private boolean lastWasMultiplayer, lastWasTraining;
    private int pendingTrain; // 0 nenhum, 1 monstro, 2 sobrevivente
    private TextView menuStatus, bestText, endTitle, endBody;
    private TextView sensLabel, volumeLabel, micModeLabel, brightnessLabel;
    private SeekBar sensBar, volumeBar, brightnessBar;
    private final Button[] diffBtns = new Button[4];
    private final Button[] modeDiffBtns = new Button[4];
    private TextView diffDesc, modeDiffDesc;
    private Button invertBtn, qualityBtn, micBtn, bobBtn;
    private boolean lastMicMode = true;
    private boolean pendingMicStart;

    private SharedPreferences prefs() { return getSharedPreferences("jogo", MODE_PRIVATE); }
    private double sensitivity() { return 0.5 + sensBar.getProgress() / 100.0 * 1.5; }
    private float volume() { return volumeBar.getProgress() / 100f; }
    private int qualityMode() { return prefs().getInt("qualityMode", 0); }
    private boolean leveForced() { return qualityMode() == 1; }
    private Logic.Difficulty difficulty() {
        return Logic.difficultyFromPref(prefs().getInt("diff", 1));
    }

    /** Migra a preferência antiga (Fácil/Normal/Pesadelo) uma vez:
     *  Normal vira Médio, Pesadelo continua Pesadelo (0.6.0). */
    private void migrateDifficultyPref() {
        SharedPreferences pr = prefs();
        if (!pr.getBoolean("diffV2", false)) {
            int migrated = Logic.migrateDifficultyPref(
                    pr.getInt("diff", 1), false);
            pr.edit().putInt("diff", migrated).putBoolean("diffV2", true).apply();
        }
    }

    /** Linha com as 4 dificuldades + descrição da escolhida. */
    private LinearLayout difficultyRow(Button[] store, TextView descLabel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Logic.Difficulty[] all = Logic.Difficulty.values();
        for (int i = 0; i < all.length; i++) {
            final int idx = i;
            store[i] = smallBtn(Logic.difficultyName(all[i]));
            store[i].setOnClickListener(v -> setDifficulty(idx));
            row.addView(store[i]);
        }
        return row;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        migrateDifficultyPref();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        game = new GameView(this);
        game.setListener(this);
        hud = new HudView(this, game);
        hud.setCallback(this);
        root.addView(game, new FrameLayout.LayoutParams(-1, -1));
        root.addView(hud, new FrameLayout.LayoutParams(-1, -1));
        menuPanel = buildMenu();
        endPanel = buildEndPanel();
        root.addView(menuPanel, new FrameLayout.LayoutParams(-1, -1));
        root.addView(endPanel, new FrameLayout.LayoutParams(-1, -1));
        endPanel.setVisibility(View.GONE);
        setContentView(root);
        updateBestText();
        refreshOptionButtons();
        game.setVolume(prefs().getInt("volume", 85) / 100f);
        game.setBrightnessPref(prefs().getInt("brightness", 50));
        game.setQualityMode(qualityMode());
        game.setShowFps(prefs().getBoolean("showFps", false));
        game.startMenuAmbience();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
        return t;
    }

    private GradientDrawable rounded(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(7));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private Button btn(String s, boolean primary, float sp, int heightDp) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(sp);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setLetterSpacing(0.08f);
        b.setBackground(rounded(primary ? Color.argb(242, 110, 20, 20)
                        : Color.argb(190, 10, 11, 15),
                primary ? Color.argb(220, 255, 110, 95)
                        : Color.argb(110, 255, 255, 255)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(heightDp));
        lp.setMargins(dp(10), dp(5), dp(10), dp(5));
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(14), dp(10), dp(14), dp(10));
        return col;
    }

    /** Encolhe a fonte até o texto caber inteiro na largura (sem quebrar). */
    private float fitTextPx(TextView view, String text, float startPx,
                            int maxWidthPx) {
        float px = startPx;
        Paint paint = view.getPaint();
        while (px > 10f) {
            paint.setTextSize(px);
            if (paint.measureText(text) <= maxWidthPx) break;
            px *= 0.94f;
        }
        return px;
    }

    private View buildMenu() {
        FrameLayout frame = new FrameLayout(this);
        // Sem capa: ao fundo, a cena 3D real do jogo mergulhada no
        // escuro (0.5.3) — só os olhos vermelhos do monstro à direita.
        // Véu mais fechado à esquerda pra tipografia respirar; à
        // direita transparente pra não apagar os olhos.
        GradientDrawable shade = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.argb(215, 3, 3, 6), Color.argb(95, 3, 3, 6),
                        Color.argb(0, 3, 3, 6)});
        frame.setBackground(shade);

        // Layout calculado da tela real (0.5.2): a coluna do título tem
        // largura EXPLÍCITA e a fonte se ajusta a ela — na 0.5.1 a
        // coluna sem largura foi medida estreita e quebrou o título
        // em "NÃ / O" no aparelho do Davi.
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        MenuLayout layout = MenuLayout.compute(dm.widthPixels, dm.heightPixels,
                dm.density, dm.scaledDensity / dm.density);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView kicker = tv(MenuLayout.KICKER, 11,
                Color.rgb(215, 135, 118), true);
        kicker.setGravity(Gravity.LEFT);
        kicker.setSingleLine(true);
        kicker.setLetterSpacing(0.30f);
        kicker.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                fitTextPx(kicker, MenuLayout.KICKER, layout.kickerTextPx,
                        layout.titleColWidthPx));
        titleCol.addView(kicker, new LinearLayout.LayoutParams(-1, -2));
        // Título em duas linhas controladas, cada uma numa TextView de
        // linha única: impossível quebrar no meio da palavra.
        for (String line : MenuLayout.TITLE_LINES) {
            TextView title = new TextView(this);
            title.setText(line);
            title.setSingleLine(true);
            title.setTextColor(Color.rgb(242, 240, 234));
            title.setTypeface(Typeface.create("serif", Typeface.BOLD));
            title.setLetterSpacing(0.03f);
            title.setShadowLayer(dp(6), 0, dp(2), Color.BLACK);
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    fitTextPx(title, line, layout.titleTextPx,
                            layout.titleColWidthPx));
            titleCol.addView(title, new LinearLayout.LayoutParams(-1, -2));
        }
        View rule = new View(this);
        rule.setBackgroundColor(Color.rgb(165, 36, 30));
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(dp(84), dp(3));
        ruleLp.setMargins(dp(2), dp(10), 0, dp(10));
        rule.setLayoutParams(ruleLp);
        titleCol.addView(rule);
        TextView sub = tv(MenuLayout.SUBTITLE, 13,
                Color.rgb(205, 208, 215), false);
        sub.setGravity(Gravity.LEFT);
        sub.setSingleLine(true);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                fitTextPx(sub, MenuLayout.SUBTITLE, layout.subTextPx,
                        layout.titleColWidthPx));
        titleCol.addView(sub, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(
                layout.titleColWidthPx, -2);
        titleLp.gravity = Gravity.TOP | Gravity.LEFT;
        titleLp.setMargins(layout.marginPx, dp(24), 0, 0);
        frame.addView(titleCol, titleLp);

        TextView ver = tv("versão 0.6.0", 11, Color.argb(170, 200, 203, 210), false);
        ver.setGravity(Gravity.RIGHT);
        FrameLayout.LayoutParams verLp = new FrameLayout.LayoutParams(-2, -2);
        verLp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        verLp.setMargins(0, 0, dp(16), dp(10));
        frame.addView(ver, verLp);

        // Engrenagem discreta de configurações, canto superior direito.
        Button gear = new Button(this);
        gear.setText("⚙");
        gear.setTextSize(24);
        gear.setTextColor(Color.argb(225, 235, 236, 240));
        gear.setContentDescription("Configurações");
        GradientDrawable gearBg = new GradientDrawable();
        gearBg.setShape(GradientDrawable.OVAL);
        gearBg.setColor(Color.argb(150, 10, 11, 15));
        gearBg.setStroke(dp(1), Color.argb(110, 255, 255, 255));
        gear.setBackground(gearBg);
        gear.setPadding(0, 0, 0, dp(2));
        gear.setOnClickListener(v -> { game.uiClick(); showColumn(optionsCol); });
        gearBtn = gear;
        FrameLayout.LayoutParams gearLp = new FrameLayout.LayoutParams(dp(52), dp(52));
        gearLp.gravity = Gravity.TOP | Gravity.RIGHT;
        gearLp.setMargins(0, dp(16), dp(16), 0);
        frame.addView(gear, gearLp);

        // Painel de botoes a direita, sem esconder o monstro.
        ScrollView scroll = new ScrollView(this);
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setBackground(rounded(Color.argb(215, 7, 7, 11),
                Color.argb(70, 255, 255, 255)));
        scroll.addView(holder);
        mainCol = buildMainColumn();
        modesCol = buildModesColumn();
        trainCol = buildTrainColumn();
        optionsCol = buildOptionsColumn();
        howCol = buildTextColumn("COMO JOGAR",
                "OBJETIVO\n"
                + "Escape da casa abandonada: ache a chave, cumpra as tarefas que "
                + "mudam no meio (mensagens e bilhetes) e saia pela porta da frente, "
                + "no quarto da saída.\n\n"
                + "MICROFONE REAL\n"
                + "O jogo ouve você de verdade. Sussurro faz ele investigar; "
                + "barulho alto faz ele caçar. Só o VOLUME e medido, aqui no "
                + "aparelho: nada e gravado nem enviado. Use fone de ouvido.\n\n"
                + "CONTROLES E MIRA\n"
                + "Joystick esquerdo move. Arrastar o dedo olha. A MIRA no meio "
                + "da tela mostra onde você vai interagir: mire no objeto, a "
                + "mira acende dourada com o nome da ação, e aperte USAR. "
                + "CORRER (segurar) faz barulho. AGACHAR anda devagar e quase "
                + "sem barulho, e ele te enxerga de menos longe.\n\n"
                + "LANTERNA E BATERIAS\n"
                + "A lanterna faz um circulo de luz de verdade: só aquele "
                + "circulo ilumina, o resto continua escuro. Lanterna acesa de "
                + "perto entrega você pra ele. A carga acaba: pegue as baterias "
                + "verdes espalhadas pela casa e pelo quintal (mire + USAR).\n\n"
                + "QUINTAL E MALDIÇÃO\n"
                + "As portas dos fundos levam ao quintal, a noite, com chuva e "
                + "trovão. A cerca e trancada: o quintal não e saída, mas tem "
                + "baterias, galpão e esconderijos. Cuidado com a boneca: ela "
                + "muda de lugar a cada trovoada.\n\n"
                + "ESCONDERIJOS\n"
                + "Guarda-roupas, embaixo da cama, atras da cortina do box e a "
                + "caixa grande: chegue perto e toque USAR. Se ele NAO viu você "
                + "entrar, ele perde o rastro e não te acha. Se viu entrar de "
                + "perto, ele arranca você de la. USAR de novo pra sair.\n\n"
                + "MULTIPLAYER — MONSTRO CEGO\n"
                + "Um jogador é o monstro cego: tela preta, ele só ouve os "
                + "barulhos dos outros (voz real, passos, correr) como ondas "
                + "vermelhas e corre atrás. GRITAR (sonar) revela a casa por "
                + "1s. Sobreviventes fazem as tarefas juntos, pegam a chave "
                + "e escapam; capturado vira fantasma espectador. Mesma "
                + "Wi-Fi: um cria a sala e passa o código, os outros entram. "
                + "Só o VOLUME do barulho viaja na rede, nunca sua voz. "
                + "Sem amigo por perto: treine com bot, de monstro ou de "
                + "sobrevivente.\n\n"
                + "DIFICULDADES\n"
                + "Fácil: setinha sempre mostrando o caminho, ele super "
                + "surdo e lento, casa clara. Médio: setinha só de vez em "
                + "quando, ele normal, partes escuras. Difícil: bem escuro, luar mínimo, "
                + "total, ele ouve muito bem e corre muito, sem "
                + "orientação nenhuma. Pesadelo: lanterna gasta 2x mais "
                + "rápido, ele absurdo de rápido e ouve até você "
                + "andando (só agachado é seguro), 7 missões e a casa "
                + "assombrada: espíritos, jumpscares e alucinações. "
                + "No multiplayer vale o Médio pra todo mundo.\n\n"
                + "DICAS\n"
                + "A casa tem voltas: use os corredores pra despistar. "
                + "Luminárias piscando, TV chiando e janelas abertas atraem ele. "
                + "Leia os bilhetes: eles contam onde a chave esta.");
        creditsCol = buildTextColumn("CRÉDITOS",
                "NÃO FAÇA BARULHO\n"
                + "Um jogo de terror em que o monstro ouve você de verdade.\n\n"
                + "Modelos 3D (CC0 1.0, domínio público):\n"
                + "- Kenney Furniture Kit e Prototype Kit (kenney.nl): móveis, "
                + "luminárias, banheiro, brinquedos.\n"
                + "- Mint (mint.gg): escorregador, balanço, cavalinho e gangorra "
                + "do mini parquinho.\n\n"
                + "Sons (CC0): Kenney (Impact, RPG Audio, Interface) e "
                + "OpenGameArt (bart, qubodup, Paul Wortmann, pauliuw, "
                + "tinyworlds). Trovão: Rain + Long Thunder, de WuxiaScrub "
                + "(CC0). Chuva: Rain (loopable), de Ylmir (CC0). Chiado da "
                + "TV e a trilha macabra do menu (drone, caixa de música "
                + "desafinada, sussurros e trovão distante) foram "
                + "sintetizados localmente para este jogo.\n\n"
                + "Nenhum asset de jogos conhecidos foi usado. "
                + "Detalhes completos em CRÉDITOS.md no projeto.\n\n"
                + "Privacidade: o microfone só mede volume localmente. "
                + "Nada e gravado, salvo ou enviado.");
        mpCol = buildMultiplayerColumn();
        holder.addView(modesCol);
        holder.addView(trainCol);
        holder.addView(mpCol);
        holder.addView(optionsCol);
        holder.addView(howCol);
        holder.addView(creditsCol);
        modesCol.setVisibility(View.GONE);
        trainCol.setVisibility(View.GONE);
        mpCol.setVisibility(View.GONE);
        optionsCol.setVisibility(View.GONE);
        howCol.setVisibility(View.GONE);
        creditsCol.setVisibility(View.GONE);
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                layout.panelWidthPx, -1);
        scrollLp.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
        scrollLp.setMargins(0, dp(6), dp(14), dp(6));
        subPanel = scroll;
        scroll.setVisibility(View.GONE);
        frame.addView(scroll, scrollLp);
        // Botões do menu principal: embaixo, à esquerda, sobre a cena.
        FrameLayout.LayoutParams mainLp = new FrameLayout.LayoutParams(
                layout.buttonWidthPx, -2);
        mainLp.gravity = Gravity.BOTTOM | Gravity.LEFT;
        mainLp.setMargins(layout.marginPx, 0, 0, dp(24));
        frame.addView(mainCol, mainLp);
        return frame;
    }

    private MenuNav.Screen screenOf(LinearLayout col) {
        if (col == modesCol) return MenuNav.Screen.MODES;
        if (col == mpCol) return MenuNav.Screen.MULTIPLAYER;
        if (col == trainCol) return MenuNav.Screen.TRAIN;
        if (col == howCol) return MenuNav.Screen.HOW;
        if (col == optionsCol) return MenuNav.Screen.SETTINGS;
        if (col == creditsCol) return MenuNav.Screen.CREDITS;
        return MenuNav.Screen.MAIN;
    }

    private LinearLayout columnOf(MenuNav.Screen screen) {
        switch (screen) {
            case MODES: return modesCol;
            case MULTIPLAYER: return mpCol;
            case TRAIN: return trainCol;
            case HOW: return howCol;
            case SETTINGS: return optionsCol;
            case CREDITS: return creditsCol;
            default: return mainCol;
        }
    }

    private void showColumn(LinearLayout which) {
        currentScreen = screenOf(which);
        boolean main = which == mainCol;
        mainCol.setVisibility(main ? View.VISIBLE : View.GONE);
        if (subPanel != null) subPanel.setVisibility(main ? View.GONE : View.VISIBLE);
        if (gearBtn != null) gearBtn.setVisibility(main ? View.VISIBLE : View.GONE);
        LinearLayout[] all = {modesCol, trainCol, mpCol, optionsCol, howCol, creditsCol};
        for (LinearLayout col : all) {
            col.setVisibility(col == which ? View.VISIBLE : View.GONE);
        }
        // Transição suave entre telas.
        which.setAlpha(0f);
        which.animate().alpha(1f).setDuration(180).start();
    }

    private void goBack() {
        if (currentScreen == MenuNav.Screen.MULTIPLAYER && net != null) {
            net.close(); net = null;
            lobbyText.setText("");
        }
        showColumn(columnOf(MenuNav.backTarget(currentScreen)));
    }

    /** Menu principal: SÓ JOGAR e CRÉDITOS (engrenagem fica no canto). */
    private LinearLayout buildMainColumn() {
        LinearLayout col = column();
        col.setPadding(dp(4), dp(4), dp(4), dp(4));
        Button play = btn("JOGAR", true, 24, 68);
        play.setOnClickListener(v -> { game.uiClick(); showColumn(modesCol); });
        col.addView(play);
        Button credits = btn("CRÉDITOS", false, 16, 52);
        credits.setOnClickListener(v -> { game.uiClick(); showColumn(creditsCol); });
        col.addView(credits);
        return col;
    }

    /** Seleção de modo atrás de JOGAR: nada se perde. */
    private LinearLayout buildModesColumn() {
        LinearLayout col = column();
        col.addView(tv("JOGAR", 22, Color.WHITE, true));
        Button single = btn("Sobrevivência", true, 19, 62);
        single.setOnClickListener(v -> {
            game.uiClick();
            if (prefs().getBoolean("micMode", true)) requestMicAndStart();
            else startGame(false);
        });
        col.addView(single);
        col.addView(tv("Sozinho contra ele: ache a chave, cumpra as tarefas "
                + "e escape em silêncio.", 12, Color.rgb(190, 195, 205), false));
        col.addView(tv("Dificuldade", 13, Color.rgb(255, 220, 150), true));
        modeDiffDesc = tv("", 12, Color.rgb(190, 195, 205), false);
        col.addView(difficultyRow(modeDiffBtns, modeDiffDesc));
        col.addView(modeDiffDesc);
        Button mp = btn("Multiplayer — monstro cego", false, 17, 58);
        mp.setOnClickListener(v -> {
            game.uiClick();
            showColumn(mpCol);
            // Sobrevivente usa o microfone real: pede a permissão já no lobby.
            if (prefs().getBoolean("micMode", true)
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                            != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO}, 8);
            }
        });
        col.addView(mp);
        col.addView(tv("2 a 5 jogadores na mesma Wi-Fi: um é o monstro cego "
                + "e só ouve os barulhos dos outros.", 12,
                Color.rgb(190, 195, 205), false));
        Button train = btn("Treino com bot", false, 17, 58);
        train.setOnClickListener(v -> { game.uiClick(); showColumn(trainCol); });
        col.addView(train);
        Button how = btn("Como jogar", false, 16, 54);
        how.setOnClickListener(v -> { game.uiClick(); showColumn(howCol); });
        col.addView(how);
        menuStatus = tv("", 13, Color.rgb(255, 180, 120), false);
        col.addView(menuStatus);
        Button back = btn("Voltar", false, 16, 54);
        back.setOnClickListener(v -> { game.uiClick(); goBack(); });
        col.addView(back);
        return col;
    }

    /** Treino solo com bot (1 celular), dos dois lados. */
    private LinearLayout buildTrainColumn() {
        LinearLayout col = column();
        col.addView(tv("TREINO COM BOT", 20, Color.WHITE, true));
        col.addView(tv("Pra provar o modo monstro cego sem precisar de "
                + "outra pessoa.", 12, Color.rgb(190, 195, 205), false));
        Button trainMonster = btn("Treinar de MONSTRO CEGO", true, 16, 58);
        trainMonster.setOnClickListener(v -> {
            game.uiClick();
            pendingTrain = 1;
            startGame(false); // monstro não precisa de microfone
        });
        col.addView(trainMonster);
        col.addView(tv("Você de tela preta, caçando o bot sobrevivente "
                + "só pelo barulho.", 12, Color.rgb(190, 195, 205), false));
        Button trainSurvivor = btn("Treinar de SOBREVIVENTE", false, 16, 58);
        trainSurvivor.setOnClickListener(v -> {
            game.uiClick();
            pendingTrain = 2;
            if (prefs().getBoolean("micMode", true)) requestMicAndStart();
            else startGame(false);
        });
        col.addView(trainSurvivor);
        col.addView(tv("Você escapando do bot monstro cego, que só ouve.",
                12, Color.rgb(190, 195, 205), false));
        Button back = btn("Voltar", false, 16, 54);
        back.setOnClickListener(v -> { game.uiClick(); goBack(); });
        col.addView(back);
        return col;
    }

    private EditText input(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.rgb(150, 155, 165));
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setBackground(rounded(Color.argb(205, 24, 26, 34),
                Color.argb(140, 255, 255, 255)));
        e.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.setMargins(dp(10), dp(5), dp(10), dp(5));
        e.setLayoutParams(lp);
        return e;
    }

    private String playerName() {
        String n = nameInput.getText().toString().trim();
        if (n.isEmpty()) n = "Davi";
        prefs().edit().putString("playerName", n).apply();
        return n;
    }

    private LinearLayout buildMultiplayerColumn() {
        LinearLayout col = column();
        col.addView(tv("MULTIPLAYER", 22, Color.WHITE, true));
        col.addView(tv("Um jogador é o MONSTRO CEGO: tela preta, ele só ouve "
                + "os barulhos dos outros e corre atrás. Sobreviventes fazem "
                + "as tarefas e escapam em silêncio. Mesma Wi-Fi, 2 a 5 "
                + "jogadores. Só o volume do barulho viaja na rede.",
                12, Color.rgb(205, 210, 220), false));
        nameInput = input("Seu nome", prefs().getString("playerName", "Davi"));
        col.addView(nameInput);
        Button host = btn("Criar sala (eu sou o host)", true, 16, 56);
        host.setOnClickListener(v -> {
            game.uiClick();
            mpStatus.setText("Criando sala...");
            new Thread(() -> {
                try {
                    if (net != null) net.close();
                    net = NetPlay.host(playerName(), this);
                    runOnUiThread(() -> mpStatus.setText(
                            "Sala criada! Código: " + net.roomCode()
                            + "\nIP: " + net.hostIp()
                            + "\nPeça pros amigos entrarem com o código "
                            + "(mesma Wi-Fi) e toque em INICIAR."));
                } catch (IOException e) {
                    runOnUiThread(() -> mpStatus.setText(
                            "Não deu pra criar a sala: " + e.getMessage()
                            + "\nConfira se o Wi-Fi está ligado."));
                }
            }).start();
        });
        col.addView(host);
        roomInput = input("Código da sala (4 dígitos) ou IP", "");
        col.addView(roomInput);
        Button join = btn("Entrar na sala", false, 16, 56);
        join.setOnClickListener(v -> {
            game.uiClick();
            String target = roomInput.getText().toString().trim();
            if (target.isEmpty()) {
                mpStatus.setText("Digite o código da sala que o host passou.");
                return;
            }
            mpStatus.setText("Procurando a sala " + target + "...");
            new Thread(() -> {
                try {
                    if (net != null) net.close();
                    net = NetPlay.join(playerName(), target, this);
                    runOnUiThread(() -> mpStatus.setText(
                            "Conectado! Esperando o host iniciar..."));
                } catch (IOException e) {
                    runOnUiThread(() -> mpStatus.setText(
                            "Não achei a sala: " + e.getMessage()
                            + "\nMesma Wi-Fi? Código certo? Host criou a sala?"));
                }
            }).start();
        });
        col.addView(join);
        Button discover = btn("Procurar salas na Wi-Fi", false, 15, 50);
        discover.setOnClickListener(v -> {
            game.uiClick();
            mpStatus.setText("Procurando salas...");
            new Thread(() -> {
                List<NetPlay.RoomInfo> rooms = NetPlay.discover(2200);
                runOnUiThread(() -> {
                    if (rooms.isEmpty()) {
                        mpStatus.setText("Nenhuma sala encontrada. "
                                + "O host precisa criar a sala primeiro "
                                + "(mesma Wi-Fi).");
                    } else {
                        StringBuilder sb = new StringBuilder("Salas achadas:\n");
                        for (NetPlay.RoomInfo r : rooms) {
                            sb.append("• ").append(r.hostName)
                                    .append(" — código ").append(r.code)
                                    .append(" (").append(r.players)
                                    .append(" jogador(es))\n");
                        }
                        sb.append("Digite o código acima e toque Entrar.");
                        mpStatus.setText(sb.toString());
                        roomInput.setText(rooms.get(0).code);
                    }
                });
            }).start();
        });
        col.addView(discover);
        lobbyText = tv("", 13, Color.rgb(190, 235, 200), false);
        col.addView(lobbyText);
        monsterBtn = btn("👹 Quem é o monstro: sortear", false, 15, 52);
        monsterBtn.setOnClickListener(v -> {
            game.uiClick();
            if (net == null || !net.isHost()) {
                mpStatus.setText("Só o host escolhe quem é o monstro.");
                return;
            }
            List<NetPlay.PlayerInfo> ps = net.players();
            int current = -1;
            for (NetPlay.PlayerInfo pi : ps) {
                if (pi.role == NetPlay.Role.MONSTER) current = pi.id;
            }
            int next = -1;
            for (NetPlay.PlayerInfo pi : ps) {
                if (pi.id > current) { next = pi.id; break; }
            }
            if (next == -1 && !ps.isEmpty()) next = ps.get(0).id;
            if (next >= 0) net.setMonster(next);
        });
        col.addView(monsterBtn);
        startMpBtn = btn("▶ INICIAR PARTIDA (host)", true, 17, 60);
        startMpBtn.setOnClickListener(v -> {
            game.uiClick();
            if (net == null) {
                mpStatus.setText("Crie ou entre numa sala primeiro.");
                return;
            }
            if (!net.isHost()) {
                mpStatus.setText("Só o host inicia. Espera aí...");
                return;
            }
            if (net.players().size() < 2) {
                mpStatus.setText("Precisa de pelo menos 2 jogadores. "
                        + "Passe o código " + net.roomCode() + " pro amigo.");
                return;
            }
            net.startGame(System.nanoTime());
        });
        col.addView(startMpBtn);
        mpStatus = tv("", 13, Color.rgb(255, 200, 150), false);
        col.addView(mpStatus);
        Button back = btn("Voltar", false, 16, 54);
        back.setOnClickListener(v -> { game.uiClick(); goBack(); });
        col.addView(back);
        return col;
    }

    // ---- NetPlay.Listener ----
    @Override public void onLobby(List<NetPlay.PlayerInfo> players,
                                  String roomCode, String hostIp, boolean isHost) {
        runOnUiThread(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("Sala ").append(roomCode).append(" • ")
                    .append(players.size()).append("/5 jogadores\n");
            String monsterName = "sortear";
            for (NetPlay.PlayerInfo pi : players) {
                sb.append(pi.role == NetPlay.Role.MONSTER ? "👹 " : "🏃 ")
                        .append(pi.name)
                        .append(pi.connected ? "" : " (caiu)")
                        .append("\n");
                if (pi.role == NetPlay.Role.MONSTER) monsterName = pi.name;
            }
            lobbyText.setText(sb.toString());
            monsterBtn.setText("👹 Quem é o monstro: " + monsterName
                    + (isHost ? " (toque pra trocar)" : ""));
        });
    }

    @Override public void onStart(long seed, int myId, NetPlay.Role role,
                                  List<NetPlay.PlayerInfo> players) {
        runOnUiThread(() -> {
            lastWasMultiplayer = true;
            lastWasTraining = false;
            boolean mic = role != NetPlay.Role.MONSTER
                    && prefs().getBoolean("micMode", true)
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED;
            lastMicMode = mic;
            menuPanel.setVisibility(View.GONE);
            endPanel.setVisibility(View.GONE);
            game.startMultiplayer(net, seed, myId, role, players, mic,
                    sensitivity(), difficulty(),
                    prefs().getBoolean("invert", false), leveForced(),
                    volume(), prefs().getBoolean("reduceBob", false));
            game.setQualityMode(qualityMode());
            game.setShowFps(prefs().getBoolean("showFps", false));
            hud.invalidate();
        });
    }

    @Override public void onMessage(int fromId, String type, String payload) {
        game.onNetMessage(fromId, type, payload);
    }

    @Override public void onError(String message) {
        runOnUiThread(() -> mpStatus.setText(message));
    }

    @Override public void onDisconnected(String message) {
        runOnUiThread(() -> {
            mpStatus.setText(message);
            game.onNetDisconnected(message);
        });
    }

    private LinearLayout buildOptionsColumn() {
        LinearLayout col = column();
        col.addView(tv("CONFIGURAÇÕES", 20, Color.WHITE, true));
        col.addView(tv("Microfone", 14, Color.rgb(255, 220, 150), true));
        micBtn = btn("", false, 14, 50);
        micBtn.setOnClickListener(v -> {
            boolean now = !prefs().getBoolean("micMode", true);
            prefs().edit().putBoolean("micMode", now).apply();
            game.uiClick();
            refreshOptionButtons();
        });
        col.addView(micBtn);
        micModeLabel = tv("", 12, Color.rgb(190, 195, 205), false);
        col.addView(micModeLabel);
        col.addView(tv("Dificuldade", 14, Color.rgb(255, 220, 150), true));
        diffDesc = tv("", 12, Color.rgb(190, 195, 205), false);
        col.addView(difficultyRow(diffBtns, diffDesc));
        col.addView(diffDesc);
        col.addView(tv("No multiplayer vale o Médio pra todo mundo "
                + "(justo e sincronizado).",
                11, Color.rgb(150, 155, 165), false));

        sensLabel = tv("", 14, Color.rgb(255, 220, 150), true);
        col.addView(sensLabel);
        sensBar = seek(prefs().getInt("sens", 33), p -> {
            prefs().edit().putInt("sens", p).apply();
            updateSensLabel();
        });
        col.addView(sensBar);
        updateSensLabel();

        volumeLabel = tv("", 14, Color.rgb(255, 220, 150), true);
        col.addView(volumeLabel);
        volumeBar = seek(prefs().getInt("volume", 85), p -> {
            prefs().edit().putInt("volume", p).apply();
            game.setVolume(p / 100f);
            updateVolumeLabel();
        });
        col.addView(volumeBar);
        updateVolumeLabel();

        brightnessLabel = tv("", 14, Color.rgb(255, 220, 150), true);
        col.addView(brightnessLabel);
        brightnessBar = seek(prefs().getInt("brightness", 50), p -> {
            prefs().edit().putInt("brightness", p).apply();
            game.setBrightnessPref(p);
            updateBrightnessLabel();
        });
        col.addView(brightnessBar);
        updateBrightnessLabel();

        invertBtn = btn("", false, 14, 50);
        invertBtn.setOnClickListener(v -> {
            boolean now = !prefs().getBoolean("invert", false);
            prefs().edit().putBoolean("invert", now).apply();
            game.uiClick();
            refreshOptionButtons();
        });
        col.addView(invertBtn);
        qualityBtn = btn("", false, 14, 50);
        qualityBtn.setOnClickListener(v -> {
            int now = (qualityMode() + 1) % 3; // Auto -> Leve -> Normal
            prefs().edit().putInt("qualityMode", now).apply();
            game.setQualityMode(now);
            game.uiClick();
            refreshOptionButtons();
        });
        col.addView(qualityBtn);
        Button fpsBtn = btn("", false, 14, 50);
        fpsBtn.setId(9911);
        fpsBtn.setOnClickListener(v -> {
            boolean now = !prefs().getBoolean("showFps", false);
            prefs().edit().putBoolean("showFps", now).apply();
            game.setShowFps(now);
            game.uiClick();
            refreshOptionButtons();
        });
        col.addView(fpsBtn);
        bobBtn = btn("", false, 14, 50);
        bobBtn.setOnClickListener(v -> {
            boolean now = !prefs().getBoolean("reduceBob", false);
            prefs().edit().putBoolean("reduceBob", now).apply();
            game.uiClick();
            refreshOptionButtons();
        });
        col.addView(bobBtn);
        bestText = tv("", 14, Color.rgb(160, 230, 175), true);
        col.addView(bestText);
        Button back = btn("Voltar", true, 16, 54);
        back.setOnClickListener(v -> { game.uiClick(); goBack(); });
        col.addView(back);
        return col;
    }

    private Button smallBtn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(14);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.setMargins(dp(4), dp(5), dp(4), dp(5));
        b.setLayoutParams(lp);
        return b;
    }

    private interface SeekCallback { void onValue(int p); }

    private SeekBar seek(int initial, SeekCallback cb) {
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(initial);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(40));
        lp.setMargins(dp(18), 0, dp(18), dp(6));
        bar.setLayoutParams(lp);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                cb.onValue(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        return bar;
    }

    private LinearLayout buildTextColumn(String title, String body) {
        LinearLayout col = column();
        col.addView(tv(title, 20, Color.WHITE, true));
        TextView text = tv(body, 13, Color.rgb(222, 225, 232), false);
        text.setGravity(Gravity.LEFT);
        col.addView(text);
        Button back = btn("Voltar", true, 16, 54);
        back.setOnClickListener(v -> { game.uiClick(); goBack(); });
        col.addView(back);
        return col;
    }

    private void setDifficulty(int d) {
        prefs().edit().putInt("diff", d).apply();
        game.uiClick();
        refreshOptionButtons();
    }

    private void markSelected(Button b, boolean selected) {
        b.setBackground(rounded(selected ? Color.argb(235, 122, 24, 24)
                        : Color.argb(205, 24, 26, 34),
                selected ? Color.rgb(255, 120, 105)
                        : Color.argb(140, 255, 255, 255)));
    }

    private void refreshOptionButtons() {
        int d = prefs().getInt("diff", 1);
        for (int i = 0; i < 4; i++) {
            if (diffBtns[i] != null) markSelected(diffBtns[i], d == i);
            if (modeDiffBtns[i] != null) markSelected(modeDiffBtns[i], d == i);
        }
        String desc = Logic.difficultyDescription(difficulty());
        if (diffDesc != null) diffDesc.setText(desc);
        if (modeDiffDesc != null) modeDiffDesc.setText(desc);
        if (invertBtn != null) {
            invertBtn.setText("Inverter câmera: "
                    + (prefs().getBoolean("invert", false) ? "LIGADO" : "desligado"));
            qualityBtn.setText("Qualidade gráfica: "
                    + (qualityMode() == 0 ? "Automática (recomendado)"
                            : qualityMode() == 1 ? "Leve" : "Normal"));
            Button fpsBtn = findViewById(9911);
            if (fpsBtn != null) {
                fpsBtn.setText("Mostrar FPS: "
                        + (prefs().getBoolean("showFps", false) ? "LIGADO" : "desligado"));
            }
            bobBtn.setText("Reduzir balanço da câmera: "
                    + (prefs().getBoolean("reduceBob", false) ? "LIGADO" : "desligado"));
        }
        if (micBtn != null) {
            boolean mic = prefs().getBoolean("micMode", true);
            micBtn.setText(mic ? "Microfone real: LIGADO" : "Sem microfone (simulado)");
            micModeLabel.setText(mic
                    ? "Ele ouve sua voz de verdade. Use fone."
                    : "Correr e interagir fazem o barulho.");
        }
    }

    private void updateSensLabel() {
        double s = sensitivity();
        String nivel = s < 0.8 ? "leve (perdoa barulho)"
                : s < 1.3 ? "normal" : "cruel (ouve tudo)";
        sensLabel.setText("Sensibilidade do microfone: " + nivel);
    }

    private void updateVolumeLabel() {
        volumeLabel.setText("Volume dos sons: " + volumeBar.getProgress() + "%");
    }

    private void updateBrightnessLabel() {
        int p = brightnessBar.getProgress();
        brightnessLabel.setText("Brilho: " + p + "%"
                + (p == 50 ? " (padrão)" : ""));
    }

    private View buildEndPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        // Sem capa: véu escuro sobre a cena 3D do próprio jogo.
        col.setBackgroundColor(Color.argb(205, 5, 5, 8));
        col.setPadding(dp(24), dp(16), dp(24), dp(16));
        TextView endKicker = tv("NÃO FAÇA BARULHO", 12,
                Color.rgb(205, 120, 105), true);
        endKicker.setLetterSpacing(0.32f);
        col.addView(endKicker);
        endTitle = tv("", 34, Color.WHITE, true);
        endTitle.setTypeface(Typeface.create("serif", Typeface.BOLD));
        endBody = tv("", 16, Color.rgb(220, 223, 230), false);
        col.addView(endTitle);
        col.addView(endBody);
        Button again = btn("Jogar de novo", true, 18, 60);
        LinearLayout.LayoutParams againLp = new LinearLayout.LayoutParams(dp(340), dp(60));
        againLp.gravity = Gravity.CENTER_HORIZONTAL;
        againLp.setMargins(dp(10), dp(5), dp(10), dp(5));
        again.setLayoutParams(againLp);
        again.setOnClickListener(v -> {
            endPanel.setVisibility(View.GONE);
            if (lastWasMultiplayer) {
                showMenu();
                showColumn(mpCol);
            } else if (lastWasTraining) {
                showMenu();
                showColumn(trainCol);
            } else if (lastMicMode) requestMicAndStart();
            else startGame(false);
        });
        col.addView(again);
        Button menu = btn("Voltar ao menu", false, 16, 54);
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(dp(340), dp(54));
        menuLp.gravity = Gravity.CENTER_HORIZONTAL;
        menuLp.setMargins(dp(10), dp(5), dp(10), dp(5));
        menu.setLayoutParams(menuLp);
        menu.setOnClickListener(v -> showMenu());
        col.addView(menu);
        return col;
    }

    private void updateBestText() {
        float best = prefs().getFloat("best", -1);
        bestText.setText(best > 0 ? "Melhor fuga: " + Logic.formatTime(best) : "");
    }

    private void requestMicAndStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            startGame(true);
        } else {
            pendingMicStart = true;
            menuStatus.setText("O Android vai pedir o microfone. "
                    + "E só pra medir o volume, sem gravar nada.");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 7 && pendingMicStart) {
            pendingMicStart = false;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                startGame(true);
            } else {
                showMenu();
                showColumn(modesCol);
                menuStatus.setText("Sem microfone ele não ouve você de verdade.\n"
                        + "Você pode jogar no modo sem microfone (engrenagem "
                        + "de configurações) ou permitir o acesso.");
            }
        }
    }

    private void startGame(boolean micMode) {
        lastMicMode = micMode;
        lastWasMultiplayer = false;
        lastWasTraining = pendingTrain != 0;
        menuPanel.setVisibility(View.GONE);
        endPanel.setVisibility(View.GONE);
        if (pendingTrain != 0) {
            game.startTraining(pendingTrain == 1, micMode, sensitivity(),
                    difficulty(), prefs().getBoolean("invert", false),
                    leveForced(), volume(),
                    prefs().getBoolean("reduceBob", false));
            pendingTrain = 0;
        } else {
            game.startGame(micMode, sensitivity(), difficulty(),
                    prefs().getBoolean("invert", false),
                    leveForced(), volume(),
                    prefs().getBoolean("reduceBob", false));
        }
        game.setQualityMode(qualityMode());
        game.setShowFps(prefs().getBoolean("showFps", false));
        hud.invalidate();
    }

    private void showMenu() {
        if (net != null) { net.close(); net = null; }
        game.stopToIdle();
        endPanel.setVisibility(View.GONE);
        menuPanel.setVisibility(View.VISIBLE);
        showColumn(mainCol);
        updateBestText();
        refreshOptionButtons();
        game.setVolume(volume());
        game.startMenuAmbience();
    }

    // ---- GameView.Listener ----
    @Override public void onGameEnd(boolean win, double seconds, int heard,
                                    double maxRelDb, String grade) {
        runOnUiThread(() -> {
            if (win) {
                float best = prefs().getFloat("best", -1);
                boolean record = best < 0 || seconds < best;
                if (record) prefs().edit().putFloat("best", (float) seconds).apply();
                endTitle.setText("VOCÊ ESCAPOU!");
                endTitle.setTextColor(Color.rgb(140, 235, 165));
                endBody.setText("\nTempo: " + Logic.formatTime(seconds)
                        + (record ? "  novo recorde!" : "")
                        + "\nEle ouviu você " + heard + " vez(es)"
                        + "\nBarulho maximo: +" + Math.round(maxRelDb)
                        + " dB acima do quarto"
                        + "\nNota: " + grade + "\n");
            } else {
                endTitle.setText("ELE PEGOU VOCÊ");
                endTitle.setTextColor(Color.rgb(255, 95, 85));
                endBody.setText("\nVoce aguentou " + Logic.formatTime(seconds)
                        + "\nEle ouviu você " + heard + " vez(es)"
                        + "\nBarulho maximo: +" + Math.round(maxRelDb)
                        + " dB acima do quarto"
                        + "\n\nDa próxima vez... mais silêncio. "
                        + "Agache, apague a lanterna, esconda-se.\n");
            }
            endPanel.setVisibility(View.VISIBLE);
        });
    }

    @Override public void onCaughtVibrate() {
        Vibrator vib = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vib != null) {
            vib.vibrate(VibrationEffect.createWaveform(
                    new long[]{0, 220, 70, 320, 70, 420}, -1));
        }
    }

    // ---- HudView.Callback ----
    @Override public void onPauseToggle() {
        game.setPaused(!game.paused);
        hud.invalidate();
    }

    @Override public void onMenu() { showMenu(); }

    /** Se o Android segurar o áudio até o primeiro toque, a trilha
     *  macabra do menu começa aí, sem travar nada. */
    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (game.state == GameView.State.IDLE
                && menuPanel.getVisibility() == View.VISIBLE) {
            game.startMenuAmbience();
        }
    }

    @Override protected void onPause() {
        super.onPause();
        game.stopMenuAmbience();
        if (game.state == GameView.State.PLAYING
                || game.state == GameView.State.CALIBRATING) {
            game.setPaused(true);
        } else if (game.state == GameView.State.IDLE) {
            game.stopToIdle();
        }
        game.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        game.onResume();
        if (game.state == GameView.State.IDLE
                && menuPanel.getVisibility() == View.VISIBLE) {
            game.startMenuAmbience();
        }
        hud.invalidate();
    }

    @Override protected void onDestroy() {
        if (net != null) { net.close(); net = null; }
        game.releaseAll();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (game.state == GameView.State.PLAYING
                || game.state == GameView.State.CALIBRATING) {
            if (!game.paused) onPauseToggle();
            else showMenu();
        } else if (endPanel.getVisibility() == View.VISIBLE) {
            showMenu();
        } else if (currentScreen != MenuNav.Screen.MAIN
                && menuPanel.getVisibility() == View.VISIBLE) {
            goBack();
        } else {
            super.onBackPressed();
        }
    }
}
