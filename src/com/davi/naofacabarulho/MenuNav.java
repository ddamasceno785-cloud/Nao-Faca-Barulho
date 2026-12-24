package com.davi.naofacabarulho;

/**
 * Navegação do menu (0.5.1) — lógica pura, testável fora do aparelho.
 *
 * Menu principal limpo, estilo jogo profissional: só JOGAR e CRÉDITOS,
 * mais o ícone de engrenagem (configurações) num canto. Todo o resto
 * vive atrás de JOGAR (modos) ou da engrenagem (configurações).
 */
public final class MenuNav {
    public enum Screen { MAIN, MODES, MULTIPLAYER, TRAIN, HOW, SETTINGS, CREDITS }

    private MenuNav() {}

    /** Botões de texto do menu principal — só estes dois. */
    public static String[] mainButtons() {
        return new String[]{"JOGAR", "CRÉDITOS"};
    }

    /** A engrenagem é um ícone discreto, não um botão de texto. */
    public static boolean mainHasSettingsGear() { return true; }

    /** O que JOGAR abre: seleção de modo limpa, sem perder nenhuma função. */
    public static String[] modeButtons() {
        return new String[]{"Sobrevivência", "Multiplayer — monstro cego",
                "Treino com bot", "Como jogar"};
    }

    /** Tudo que mora em CONFIGURAÇÕES (engrenagem). */
    public static String[] settingsItems() {
        return new String[]{"Dificuldade", "Microfone real",
                "Sensibilidade do microfone", "Volume dos sons",
                "Inverter câmera", "Reduzir balanço da câmera",
                "Qualidade gráfica", "Mostrar FPS", "Melhor fuga"};
    }

    /** Para onde o "Voltar" (botão e tecla voltar) leva de cada tela. */
    public static Screen backTarget(Screen s) {
        switch (s) {
            case MULTIPLAYER:
            case TRAIN:
            case HOW:
                return Screen.MODES;
            case MODES:
            case SETTINGS:
            case CREDITS:
            default:
                return Screen.MAIN;
        }
    }
}
