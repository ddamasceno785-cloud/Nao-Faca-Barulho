#!/usr/bin/env python3
"""Prévia composta da tela de menu 0.5.3 (1600x720, como o Moto e22).

Não é captura do aparelho (sem emulador aqui): é uma composição fiel
ao layout real do menu — mesmas posições, tamanhos (MenuLayout),
cores, textos e botões — sobre uma cena desenhada com os mesmos
elementos do menu 3D. Na 0.5.3 o menu é quase preto (pedido do
Davi): casa e monstro mergulhados na escuridão, só os dois olhos
vermelhos visíveis à direita.
"""
from PIL import Image, ImageDraw, ImageFilter, ImageFont

SS = 2  # supersampling
W, H = 1600 * SS, 720 * SS
SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"
SANS = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
SANS_R = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"


def font(path, px):
    return ImageFont.truetype(path, int(px * SS))


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


img = Image.new("RGB", (W, H), (5, 5, 9))
d = ImageDraw.Draw(img, "RGBA")

# ---- sala: parede do fundo, laterais em perspectiva, chão de tábuas
for y in range(H):
    d.line([(0, y), (W, y)], fill=lerp((16, 15, 20), (6, 6, 10), y / H))
# parede do fundo (retângulo central) com papel de parede listrado
bx0, by0, bx1, by1 = 300 * SS, 40 * SS, 1420 * SS, 520 * SS
d.rectangle([bx0, by0, bx1, by1], fill=(38, 34, 36))
for x in range(bx0, bx1, 46 * SS):
    d.line([(x, by0), (x, by1)], fill=(30, 27, 30), width=10 * SS)
# manchas
import random
rng = random.Random(7)
for _ in range(90):
    x, y = rng.uniform(bx0, bx1), rng.uniform(by0, by1)
    r = rng.uniform(6, 42) * SS
    d.ellipse([x - r, y - r, x + r, y + r], fill=(20, 18, 20, 60))
# laterais
d.polygon([(0, 0), (bx0, by0), (bx0, by1), (0, H)], fill=(24, 21, 24))
d.polygon([(W, 0), (bx1, by0), (bx1, by1), (W, H)], fill=(20, 18, 22))
d.polygon([(0, 0), (W, 0), (bx1, by0), (bx0, by0)], fill=(12, 11, 15))
# chão com tábuas convergindo
d.polygon([(0, H), (bx0, by1), (bx1, by1), (W, H)], fill=(34, 26, 20))
for i in range(-6, 15):
    x_top = 300 * SS + i * 80 * SS
    x_bot = -400 * SS + i * 190 * SS
    d.line([(x_top, by1), (x_bot, H)], fill=(22, 16, 12), width=3 * SS)
for j in range(5):
    y = by1 + int((H - by1) * (j / 5) ** 1.6)
    d.line([(0, y), (W, y)], fill=(24, 18, 13, 140), width=2 * SS)
# rodapé
d.rectangle([bx0, by1 - 14 * SS, bx1, by1], fill=(18, 15, 15))

# ---- janela com luar à esquerda do fundo
wx0, wy0, wx1, wy1 = 430 * SS, 110 * SS, 610 * SS, 360 * SS
d.rectangle([wx0 - 10 * SS, wy0 - 10 * SS, wx1 + 10 * SS, wy1 + 10 * SS],
            fill=(52, 42, 34))
d.rectangle([wx0, wy0, wx1, wy1], fill=(26, 36, 54))
d.ellipse([wx1 - 70 * SS, wy0 + 26 * SS, wx1 - 26 * SS, wy0 + 70 * SS],
          fill=(205, 215, 230))
d.line([((wx0 + wx1) // 2, wy0), ((wx0 + wx1) // 2, wy1)],
       fill=(52, 42, 34), width=8 * SS)
d.line([(wx0, (wy0 + wy1) // 2), (wx1, (wy0 + wy1) // 2)],
       fill=(52, 42, 34), width=8 * SS)

# ---- porta aberta atrás do monstro (direita)
dx0, dy0, dx1, dy1 = 930 * SS, 70 * SS, 1230 * SS, 525 * SS
d.rectangle([dx0 - 16 * SS, dy0 - 16 * SS, dx1 + 16 * SS, dy1],
            fill=(58, 44, 34))
d.rectangle([dx0, dy0, dx1, dy1], fill=(8, 7, 10))
# folha da porta entreaberta
d.polygon([(dx1, dy0 + 8 * SS), (dx1 + 120 * SS, dy0 + 55 * SS),
           (dx1 + 120 * SS, dy1 - 10 * SS), (dx1, dy1)], fill=(66, 50, 38))
d.ellipse([dx1 + 88 * SS, 315 * SS, dx1 + 104 * SS, 331 * SS],
          fill=(30, 24, 18))

# ---- quadro torto + luminária de teto fraca
d.polygon([(700 * SS, 130 * SS), (845 * SS, 118 * SS),
           (852 * SS, 245 * SS), (707 * SS, 257 * SS)], fill=(70, 58, 44))
d.polygon([(714 * SS, 142 * SS), (832 * SS, 132 * SS),
           (838 * SS, 233 * SS), (720 * SS, 243 * SS)], fill=(28, 26, 30))
glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
gd = ImageDraw.Draw(glow)
gd.ellipse([760 * SS, -160 * SS, 1160 * SS, 240 * SS],
           fill=(255, 214, 150, 52))
# vela em mesinha à direita
gd.ellipse([1240 * SS, 330 * SS, 1560 * SS, 610 * SS],
           fill=(255, 170, 80, 66))
glow = glow.filter(ImageFilter.GaussianBlur(60 * SS))
img.paste(Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB"),
          (0, 0))
d = ImageDraw.Draw(img, "RGBA")
d.rectangle([1335 * SS, 470 * SS, 1475 * SS, 492 * SS], fill=(60, 44, 32))
d.rectangle([1352 * SS, 492 * SS, 1366 * SS, 585 * SS], fill=(44, 32, 24))
d.rectangle([1444 * SS, 492 * SS, 1458 * SS, 585 * SS], fill=(44, 32, 24))
d.rectangle([1396 * SS, 408 * SS, 1416 * SS, 470 * SS], fill=(225, 218, 200))
d.ellipse([1398 * SS, 378 * SS, 1414 * SS, 410 * SS], fill=(255, 190, 90))
d.ellipse([1402 * SS, 388 * SS, 1410 * SS, 406 * SS], fill=(255, 240, 190))

# ---- o monstro do jogo: manto, capuz, rosto pálido, olhos vermelhos
mx = 1080 * SS
# sombra no chão
d.ellipse([mx - 190 * SS, 545 * SS, mx + 190 * SS, 610 * SS],
          fill=(0, 0, 0, 170))
# manto (silhueta larga embaixo, estreita nos ombros)
cloak = [(mx - 62 * SS, 205 * SS), (mx + 62 * SS, 205 * SS),
         (mx + 118 * SS, 330 * SS), (mx + 168 * SS, 575 * SS),
         (mx + 95 * SS, 552 * SS), (mx + 40 * SS, 580 * SS),
         (mx - 15 * SS, 550 * SS), (mx - 80 * SS, 578 * SS),
         (mx - 160 * SS, 548 * SS), (mx - 112 * SS, 330 * SS)]
d.polygon(cloak, fill=(13, 13, 17))
# luz de vela na borda direita do manto
d.line([(mx + 62 * SS, 205 * SS), (mx + 118 * SS, 330 * SS),
        (mx + 168 * SS, 575 * SS)], fill=(120, 82, 52), width=5 * SS)
d.line([(mx - 62 * SS, 205 * SS), (mx - 112 * SS, 330 * SS),
        (mx - 160 * SS, 548 * SS)], fill=(70, 78, 98), width=4 * SS)
# braços longos + mãos pálidas com dedos
for side in (-1, 1):
    sx, sy = mx + side * 78 * SS, 250 * SS
    hx, hy = mx + side * 150 * SS, 470 * SS
    d.line([(sx, sy), (hx, hy)], fill=(15, 15, 19), width=34 * SS)
    d.ellipse([hx - 17 * SS, hy - 8 * SS, hx + 17 * SS, hy + 34 * SS],
              fill=(168, 156, 138))
    for f in range(-1, 2):
        d.line([(hx + f * 11 * SS, hy + 28 * SS),
                (hx + f * 15 * SS, hy + 82 * SS)],
               fill=(158, 146, 128), width=7 * SS)
# capuz
d.polygon([(mx - 74 * SS, 235 * SS), (mx - 58 * SS, 105 * SS),
           (mx, 62 * SS), (mx + 58 * SS, 105 * SS),
           (mx + 74 * SS, 235 * SS), (mx + 40 * SS, 262 * SS),
           (mx - 40 * SS, 262 * SS)], fill=(17, 17, 22))
d.line([(mx + 58 * SS, 105 * SS), (mx + 74 * SS, 235 * SS)],
       fill=(110, 76, 50), width=4 * SS)
# rosto pálido
d.ellipse([mx - 40 * SS, 108 * SS, mx + 40 * SS, 232 * SS],
          fill=(176, 164, 146))
d.ellipse([mx - 40 * SS, 108 * SS, mx + 6 * SS, 232 * SS],
          fill=(150, 138, 122))
# olhos vermelhos com brilho
for side in (-1, 1):
    ex = mx + side * 19 * SS
    d.ellipse([ex - 13 * SS, 152 * SS, ex + 13 * SS, 172 * SS],
              fill=(120, 18, 12, 110))
    d.ellipse([ex - 6 * SS, 157 * SS, ex + 6 * SS, 168 * SS],
              fill=(255, 42, 30))
# boca escura
d.ellipse([mx - 11 * SS, 198 * SS, mx + 11 * SS, 226 * SS],
          fill=(24, 10, 10))

# ---- 0.5.3: escuridão quase total sobre a cena; só os olhos ficam
dark = Image.new("RGBA", (W, H), (2, 2, 4, 243))
img = Image.alpha_composite(img.convert("RGBA"), dark).convert("RGB")
d = ImageDraw.Draw(img, "RGBA")
# brilho dos olhos (halo vermelho suave + núcleo aceso)
glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
gd = ImageDraw.Draw(glow)
for side in (-1, 1):
    ex = mx + side * 19 * SS
    gd.ellipse([ex - 46 * SS, 162 * SS - 30 * SS, ex + 46 * SS, 162 * SS + 30 * SS],
               fill=(255, 30, 18, 90))
glow = glow.filter(ImageFilter.GaussianBlur(22 * SS))
img = Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB")
d = ImageDraw.Draw(img, "RGBA")
for side in (-1, 1):
    ex = mx + side * 19 * SS
    d.ellipse([ex - 9 * SS, 154 * SS, ex + 9 * SS, 171 * SS],
              fill=(150, 16, 10))
    d.ellipse([ex - 6 * SS, 157 * SS, ex + 6 * SS, 168 * SS],
              fill=(255, 46, 32))
    d.ellipse([ex - 2 * SS, 159 * SS, ex + 2 * SS, 165 * SS],
              fill=(255, 150, 130))

# névoa baixa
fog = Image.new("RGBA", (W, H), (0, 0, 0, 0))
fd = ImageDraw.Draw(fog)
for i in range(26):
    x, y = rng.uniform(0, W), rng.uniform(520 * SS, 700 * SS)
    r = rng.uniform(90, 260) * SS
    fd.ellipse([x - r, y - r * 0.32, x + r, y + r * 0.32],
               fill=(150, 160, 180, 7))
fog = fog.filter(ImageFilter.GaussianBlur(30 * SS))
img = Image.alpha_composite(img.convert("RGBA"), fog).convert("RGB")
d = ImageDraw.Draw(img, "RGBA")

# véu à esquerda pra tipografia (igual ao jogo)
veil = Image.new("RGBA", (W, H), (0, 0, 0, 0))
vd = ImageDraw.Draw(veil)
for x in range(W):
    a = int(215 * max(0.0, 1 - x / (W * 0.62)))
    vd.line([(x, 0), (x, H)], fill=(3, 3, 6, a))
img = Image.alpha_composite(img.convert("RGBA"), veil).convert("RGB")
d = ImageDraw.Draw(img, "RGBA")

# ---- tipografia e botões (mesmas métricas do MenuLayout em 1600x720)
margin = 72 * SS
y = 36 * SS
kicker = "E L E   O U V E   V O C Ê   D E   V E R D A D E"
d.text((margin + 2 * SS, y + 2 * SS), kicker, font=font(SANS, 17),
       fill=(0, 0, 0))
d.text((margin, y), kicker, font=font(SANS, 17), fill=(215, 135, 118))
y += 34 * SS
for line in ("NÃO FAÇA", "BARULHO"):
    d.text((margin + 3 * SS, y + 3 * SS), line, font=font(SERIF, 85),
           fill=(0, 0, 0))
    d.text((margin, y), line, font=font(SERIF, 85), fill=(242, 240, 234))
    y += 92 * SS
y += 8 * SS
d.rectangle([margin + 2 * SS, y, margin + 128 * SS, y + 5 * SS],
            fill=(165, 36, 30))
y += 24 * SS
d.text((margin, y), "Ele ouve você. Escape em silêncio.",
       font=font(SANS_R, 21), fill=(205, 208, 215))

# botões JOGAR / CRÉDITOS (largura do MenuLayout: 510px em 1600x720)
bw = 510 * SS
by = H - 24 * SS - 78 * SS
d.rounded_rectangle([margin, by, margin + bw, by + 78 * SS],
                    radius=11 * SS, fill=(10, 11, 15, 205),
                    outline=(255, 255, 255, 110), width=2 * SS)
d.text((margin + bw // 2, by + 39 * SS), "CRÉDITOS",
       font=font(SANS, 24), fill=(255, 255, 255), anchor="mm")
by -= 102 * SS + 15 * SS
d.rounded_rectangle([margin, by, margin + bw, by + 102 * SS],
                    radius=11 * SS, fill=(110, 20, 20, 242),
                    outline=(255, 110, 95, 220), width=2 * SS)
d.text((margin + bw // 2, by + 51 * SS), "JOGAR",
       font=font(SANS, 36), fill=(255, 255, 255), anchor="mm")

# engrenagem no canto
gx, gy, gr = W - 62 * SS, 62 * SS, 39 * SS
d.ellipse([gx - gr, gy - gr, gx + gr, gy + gr], fill=(10, 11, 15, 170),
          outline=(255, 255, 255, 110), width=2 * SS)
import math
for i in range(8):
    a = i * math.pi / 4
    d.line([(gx + math.cos(a) * 15 * SS, gy + math.sin(a) * 15 * SS),
            (gx + math.cos(a) * 24 * SS, gy + math.sin(a) * 24 * SS)],
           fill=(235, 236, 240), width=7 * SS)
d.ellipse([gx - 16 * SS, gy - 16 * SS, gx + 16 * SS, gy + 16 * SS],
          outline=(235, 236, 240), width=6 * SS)
d.text((W - 24 * SS, H - 16 * SS), "versão 0.5.3", font=font(SANS_R, 16),
       fill=(200, 203, 210), anchor="rs")

img = img.resize((1600, 720), Image.LANCZOS)
img.save("docs/menu.png")
print("screenshot composta salva: 1600x720")
