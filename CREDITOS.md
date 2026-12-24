# Créditos de assets — Não Faça Barulho

Todos os modelos 3D e sons abaixo foram baixados da internet com licença
**CC0 (domínio público)** verificada na página/pacote de origem. Crédito não
é exigido pela licença, mas fica registrado aqui e no menu do jogo.

## Modelos 3D

- **Kenney Furniture Kit 2.0** — Kenney (www.kenney.nl)
  Página: https://kenney.nl/assets/furniture-kit
  Licença: CC0 1.0 — http://creativecommons.org/publicdomain/zero/1.0/
  Usados 44 modelos (sofá, mesas, cadeiras, camas, cozinha completa,
  banheiro, estantes, TV antiga, luminárias, plantas, caixas, tapete,
  urso de pelúcia etc.), convertidos para `assets/models.bin` por
  `tools/convert_models.py` (centralização, escala, cores dessaturadas/
  escurecidas para o clima de terror, quantização). Originais em
  `assets-src/kenney-furniture/` com o `License.txt` do pacote.

A entidade continua procedural/original (sem modelo de personagem conhecido).

## Sons (MP3 em res/raw, gerados por tools/prepare_sounds.sh)

Originais em `assets-src/sounds/`. Conversões: mono 44,1 kHz, MP3,
cortes de trecho, pitch/volume e loop com crossfade onde indicado.

### Kenney — CC0 (https://kenney.nl)
- **Impact Sounds** (https://kenney.nl/assets/impact-sounds):
  passos do jogador em madeira (step1–3) e passo pesado da entidade
  (monsterstep, pitch abaixado).
- **RPG Audio** (https://kenney.nl/assets/rpg-audio):
  porta abrindo/fechando, rangido, fechadura, chave, fusível, bilhete, vela.
- **Interface Sounds** (https://kenney.nl/assets/interface-sounds):
  clique de menu, notificação de mensagem, confirmação de tarefa, vitória.

### OpenGameArt — CC0 (https://opengameart.org)
- **Heartbeat sounds** — bart: coração lento/rápido.
  https://opengameart.org/content/heartbeat-sounds
- **Ghost breath** — qubodup: respiração ofegante do jogador e sussurro
  da entidade (trechos/pitch adaptados).
  https://opengameart.org/content/ghost-breath
- **Dark Cavern Ambient** — Paul Wortmann: ambiente em loop (trecho de
  26 s com crossfade e filtro passa-baixa, volume baixo).
  https://opengameart.org/content/dark-cavern-ambient
- **Silent beast growls** — pauliuw: rosnado de perseguição e rosnado distante.
  https://opengameart.org/content/silent-beast-growls4
- **Horror SFX** — tinyworlds: susto/captura e stinger de perseguição
  (inícios cortados dos efeitos originais).
  https://opengameart.org/content/horror-sfx

## Modelos 3D adicionados na 0.3.0

- **Kenney Furniture Kit / Prototype Kit (GLB)** — Kenney (www.kenney.nl),
  obtidos pelo espelho `codepawl/kenney-glb` no Hugging Face
  (https://huggingface.co/datasets/codepawl/kenney-glb), que declara
  licença CC0 1.0 para os kits do Kenney.
  Originais em `assets-src/kenney-extra/*.glb`: beliche, luminária de
  teto, ventilador de teto, arandela, guarda-roupa com portas, box de
  chuveiro, tapetes redondos, cadeira arredondada/moderna, mesa redonda,
  cavalo de brinquedo, sofás arredondados/de canto, balcão de cozinha,
  secadora, lixeira, travesseiro, plantas, estantes fechadas, criado-mudo,
  batente de porta, TV moderna, caixa de som, monitor, banco, mesa lateral,
  micro-ondas e armário de banheiro.
- **Mint — Playground Equipment** (https://mint.gg/free-3d-models/collection/playground-equipment):
  a página da coleção declara os modelos como **CC0** ("free for commercial
  use, no credit needed"). Usados no mini parquinho:
  - Kids Plastic Slide — https://mint.gg/free-3d-models/kids-plastic-slide
  - Wooden Swing Set — https://mint.gg/free-3d-models/wooden-swing-set
  - Spring Rider Horse — https://mint.gg/free-3d-models/spring-rider-horse
  - Playground Seesaw — https://mint.gg/free-3d-models/playground-seesaw
  Originais (ZIP OBJ) em `assets-src/mint-playground/`. As malhas densas
  (~19 mil triângulos cada) foram simplificadas por agrupamento de
  vértices para ~700–950 triângulos cada em `tools/convert_models.py`,
  com cor amostrada da textura difusa original.

## Som adicionado na 0.3.0

- **tvstatic.mp3** (chiado da TV): ruído branco sintético gerado localmente
  com ffmpeg (`anoisesrc`), sem material de terceiros.
- Cliques de lanterna, esconderijo, disjuntor, página, janela, ursinho e
  pilha reutilizam os sons CC0 acima com pitch/volume diferentes.

## Adicionados na 0.4.0

- **Logo oficial** (`assets-src/logo.png`, original em
  `assets-src/logo-original.jpg`): arte gerada a pedido do Davi e aprovada
  por ele ("Ficou incrível") — entidade de manto preto, olhos vermelhos,
  dedo de silêncio, casa abandonada com trovão e o nome NÃO FAÇA BARULHO.
  Usada como ícone do app (recorte centrado na entidade, sem o nome, nas
  densidades mdpi–xxxhdpi + ícone adaptativo), arte completa no menu,
  splash e tela final (`res/drawable-nodpi/logo_menu.webp`, 1024×1024).
- **thunder.mp3** — "Rain + Long Thunder", de **WuxiaScrub**
  (https://opengameart.org/content/rain-long-thunder), licença **CC0**
  declarada na página. Trecho do estrondo (7,5 s), mono 44,1 kHz.
- **rain.mp3** — "Rain (loopable)", de **Ylmir**
  (https://opengameart.org/content/rain-loopable), licença **CC0**
  declarada na página. Loop de 20 s com crossfade, mono 44,1 kHz.
  Originais, hashes e comandos ffmpeg em
  `assets-src/sounds/THUNDER-RAIN-credit.txt`.
- Quintal, altares, boneca, sangue seco, lua/estrelas e chuva visual são
  geometria procedural própria; nenhum asset novo de terceiros além dos
  sons e da logo acima.

## Adicionados na 0.5.0

- Nenhum asset novo de terceiros. Tarefas novas, multiplayer LAN,
  bots, luz no objetivo e textura procedural no shader são código e
  geometria próprios, reutilizando os modelos/sons CC0 acima.

## Adicionados na 0.5.1

- Nenhum asset novo. A pedido do Davi, a arte da logo saiu de dentro do
  jogo (menu, splash e tela final): o menu agora usa a cena 3D real do
  próprio jogo, com o monstro do gameplay e tipografia do sistema.
  A arte continua apenas como ícone do app (fora do jogo) e guardada em
  `assets-src/`.

## Adicionados na 0.5.2

- **menu_theme.mp3** — trilha macabra do menu (drone grave, caixa de
  música desafinada, sussurros, trovão distante, rangido), 36 s em
  loop, **sintetizada localmente** por `tools/make_menu_theme.py`;
  nenhum asset de terceiros. Correções de menu: título inteiro sem
  quebrar (layout calculado da tela) e cena do menu mais visível.
