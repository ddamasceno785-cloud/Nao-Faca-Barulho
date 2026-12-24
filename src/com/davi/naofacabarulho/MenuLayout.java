package com.davi.naofacabarulho;

/**
 * Layout do menu principal (0.5.2) — lógica pura, testável fora do
 * aparelho.
 *
 * Correção do bug da 0.5.1: a coluna do título não tinha largura
 * definida e o Android a mediu estreita demais no Moto e22, quebrando
 * "NÃO FAÇA BARULHO" em "NÃ / O". Aqui a largura da coluna e o tamanho
 * da fonte são calculados a partir da tela real: o título ocupa duas
 * linhas controladas ("NÃO FAÇA" / "BARULHO"), nunca quebra no meio
 * de palavra e nunca estoura a largura disponível, em qualquer
 * resolução/aspecto landscape (e mesmo em telas mais quadradas).
 */
public final class MenuLayout {
    public final int marginPx;
    public final int titleColWidthPx;
    public final float titleTextPx;
    public final float kickerTextPx;
    public final float subTextPx;
    public final int buttonWidthPx;
    public final int panelWidthPx;

    /** Linhas controladas do título: nunca quebra dentro da palavra. */
    public static final String[] TITLE_LINES = {"NÃO FAÇA", "BARULHO"};
    public static final String KICKER = "ELE OUVE VOCÊ DE VERDADE";
    public static final String SUBTITLE = "Ele ouve você. Escape em silêncio.";

    // Largura média conservadora por caractere, em em, para serifada
    // bold em caixa alta (inclui o letter-spacing usado no menu).
    static final float TITLE_CHAR_EM = 0.80f;
    static final float KICKER_CHAR_EM = 0.98f; // letter-spacing largo
    static final float SUB_CHAR_EM = 0.52f;

    private MenuLayout(int marginPx, int titleColWidthPx, float titleTextPx,
                       float kickerTextPx, float subTextPx,
                       int buttonWidthPx, int panelWidthPx) {
        this.marginPx = marginPx;
        this.titleColWidthPx = titleColWidthPx;
        this.titleTextPx = titleTextPx;
        this.kickerTextPx = kickerTextPx;
        this.subTextPx = subTextPx;
        this.buttonWidthPx = buttonWidthPx;
        this.panelWidthPx = panelWidthPx;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Maior linha do título, em caracteres ("BARULHO" = 7). */
    static int longestTitleLine() {
        int n = 0;
        for (String line : TITLE_LINES) n = Math.max(n, line.length());
        return n;
    }

    /** Largura estimada de um texto num tamanho de fonte, em px. */
    static float estimatedWidthPx(String text, float textPx, float charEm) {
        return text.length() * charEm * textPx;
    }

    public static MenuLayout compute(int widthPx, int heightPx,
                                     float density, float fontScale) {
        if (widthPx <= 0) widthPx = 1600;
        if (heightPx <= 0) heightPx = 720;
        if (density <= 0) density = 1.5f;
        if (fontScale <= 0) fontScale = 1f;
        float dp = density;

        int margin = (int) clamp(widthPx * 0.045f, 18f * dp, 56f * dp);
        // Coluna do título: metade esquerda da tela, com folga pro
        // monstro aparecer à direita; nunca maior que a tela.
        int colW = (int) Math.min(widthPx * 0.54f, widthPx - margin * 2);
        colW = Math.max(colW, Math.min(widthPx - margin, (int) (240f * dp)));

        // Título: limitado pela altura (imponente, mas cabendo com os
        // botões) e pela largura da coluna (nunca estoura/quebra).
        float titleByHeight = heightPx * 0.118f;
        float titleByWidth = colW / (longestTitleLine() * TITLE_CHAR_EM);
        float titlePx = Math.min(titleByHeight, titleByWidth);
        titlePx = Math.max(titlePx, 20f * dp * fontScale * 0.7f);
        // Se a fonte do usuário for enorme, a largura manda: encolhe
        // até caber (legível e inteiro vale mais que gigante quebrado).
        while (estimatedWidthPx("BARULHO", titlePx, TITLE_CHAR_EM) > colW
                && titlePx > 12f) {
            titlePx *= 0.94f;
        }

        float kickerPx = Math.min(12.5f * dp * fontScale,
                colW / (KICKER.length() * KICKER_CHAR_EM));
        float subPx = Math.min(15f * dp * fontScale,
                colW / (SUBTITLE.length() * SUB_CHAR_EM));

        int buttonW = (int) Math.min(Math.min(340f * dp, colW * 0.78f),
                widthPx * 0.44f);
        buttonW = Math.max(buttonW, Math.min(widthPx - margin * 2,
                (int) (200f * dp)));
        int panelW = (int) Math.min(420f * dp, widthPx * 0.52f);
        panelW = Math.max(panelW, Math.min(widthPx - margin,
                (int) (260f * dp)));

        return new MenuLayout(margin, colW, titlePx, kickerPx, subPx,
                buttonW, panelW);
    }

    /** O título inteiro cabe na coluna, sem quebrar palavra? */
    public boolean titleFits() {
        for (String line : TITLE_LINES) {
            if (estimatedWidthPx(line, titleTextPx, TITLE_CHAR_EM)
                    > titleColWidthPx) return false;
        }
        return estimatedWidthPx(KICKER, kickerTextPx, KICKER_CHAR_EM)
                <= titleColWidthPx + 1
                && estimatedWidthPx(SUBTITLE, subTextPx, SUB_CHAR_EM)
                <= titleColWidthPx + 1;
    }
}
