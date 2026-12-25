# Não Faça Barulho

Jogo de terror Android em primeira pessoa: escape de uma casa abandonada e
escura o mais rápido possível, sem fazer barulho na vida real. O microfone
do celular ouve você — sussurrar faz a entidade investigar; falar, rir ou
gritar faz ela caçar.

![Menu do jogo: tela escura com os olhos vermelhos da entidade](docs/menu.png)

## O jogo

Você acorda numa casa abandonada de 12 cômodos, com quintal noturno,
mini parquinho no quarto da criança, altares amaldiçoados e uma entidade
que patrulha a casa inteira. Para escapar, é preciso cumprir as tarefas
que chegam por mensagens de um número desconhecido no celular do jogo e
por bilhetes espalhados pela casa — elas mudam no meio da partida, então
nenhuma fuga é igual à outra. São 21 tipos de tarefa em ordem sorteada:
apagar velas, fechar janelas, levar o ursinho ao parquinho, ligar o
gerador no galpão, levar a boneca ao altar, jogar uma lata para distrair
a entidade pelo barulho, ficar em silêncio absoluto, sussurrar diante do
espelho e outras. No fim, a chave — escondida em local sorteado — abre a
porta de saída. Cronômetro, nota final e melhor tempo ficam salvos.

Recursos principais:

- **Microfone real** com calibração do silêncio ambiente, medidor de
  barulho e sensibilidade ajustável. Modo sem microfone (barulho
  simulado) disponível e claramente marcado.
- **Lanterna realista**: círculo luminoso definido, o resto escuro.
  Baterias espalhadas pela casa e pelo quintal recarregam a carga;
  lanterna acesa entrega você de mais longe.
- **Esconderijos** (guarda-roupas, embaixo da cama, box do banheiro,
  caixa, casinha de cachorro, galpão): se ela não viu você entrar, ela
  perde o rastro. **Agachar** anda devagar e quase sem barulho.
- **Mira central**: interagir é mirar — a mira acende sobre o objeto e
  mostra a ação. Nas dificuldades com orientação, o objeto procurado
  tem uma luz pulsante nele mesmo.
- Casa viva e animada: entidade andando, investigando e perseguindo,
  ventilador girando, balanço do parquinho se mexendo sozinho, trovões
  com relâmpago, chuva, boneca que muda de lugar a cada trovoada e
  jumpscare na captura.
- Quatro dificuldades (abaixo), opção de **Brilho** nas configurações,
  qualidade gráfica com ajuste automático de desempenho e controles
  padrão dos jogos mobile atuais (joystick grande e botões circulares).

## Novidades da v0.6.3

Versão de correção, a partir de testes no aparelho:

- A entidade agora **ataca no contato**: encostou em você caçando,
  capturou — em pé, agachado, andando ou encurralado. Parede no meio
  e esconderijo sem ser visto entrar continuam protegendo.
- Fim da perseguição injusta: ela tem **cone de visão** de verdade e
  só persegue quem viu ou ouviu. Em silêncio e fora da vista, ela
  procura no último ponto conhecido e desiste.
- O mapa **não quebra mais no gráfico baixo**: parede, chão, teto e
  porta nunca somem da frente do jogador.
- Bilhetes, interruptores, fotos e itens ficam **ancorados** em
  parede, móvel ou chão, sem flutuar nem brilhar como placa.
- Mapa mais nítido, cores controladas sem estourar e teto de FPS
  mais alto, mantendo o ajuste automático de desempenho.

## Dificuldades

A dificuldade é escolhida nas configurações ou ao iniciar a
Sobrevivência, e muda orientação, escuridão, audição e velocidade da
entidade e o número de missões:

- **Fácil** — para aprender: casa clara, setinha sempre orientando com
  direção e distância e luz no objeto procurado; entidade super surda
  e lenta; 3 missões.
- **Médio** — setinha só de vez em quando, sem distância, com luz no
  objeto; entidade e audição normais; algumas partes da casa escuras;
  4 missões.
- **Difícil** — breu, só lanterna, velas e luar fraco; entidade ouve
  muito bem (até o passo normal entrega) e corre muito; nenhuma
  orientação; 5 missões.
- **Pesadelo** — lanterna gasta o dobro, entidade mais rápida que você
  correndo e ouve até você andando (só agachado é seguro); 7 missões;
  e a casa fica muito mais assombrada: espíritos atravessando
  corredores, jumpscares repentinos, entidade falsa que some,
  sussurros, paredes respirando, passos atrás de você sem ninguém e
  bilhete que muda de texto. Mesmo assim é possível escapar:
  esconderijo sem ser visto entrar continua seguro, agachar continua
  silencioso e ela perde o rastro.

No Difícil e no Pesadelo há um mínimo de luar para distinguir
silhuetas, a lanterna tem círculo maior com penumbra ao redor e os
olhos se adaptam depois de alguns segundos no escuro. A opção
**Brilho** nas configurações permite ajustar a escuridão à tela de
cada aparelho.

## Modos de jogo

- **Sobrevivência** — a fuga completa, sozinho contra a entidade.
- **Multiplayer local — monstro cego** — 2 a 5 jogadores na mesma rede
  Wi-Fi, sem servidor. Um jogador é o monstro cego: a tela dele é preta
  e ele só enxerga ondas vermelhas na direção dos barulhos dos outros
  (voz real, passos, corrida), com um grito de sonar que revela a casa
  por um segundo. Os sobreviventes cumprem as tarefas juntos e tentam
  escapar; quem é capturado vira fantasma espectador. Crie a sala e
  compartilhe o código de 4 dígitos, ou entre por código ou IP. No
  multiplayer vale o Médio para todo mundo, para a partida ser justa e
  sincronizada.
- **Treino com bot** — jogue de monstro cego contra um sobrevivente bot,
  ou de sobrevivente contra um monstro bot que só ouve, para treinar
  com um celular só. A dificuldade escolhida escala o bot monstro.

## Como instalar

Baixe o APK na página de
[releases](https://github.com/ddamasceno785-cloud/Nao-Faca-Barulho/releases)
e instale no Android. Requer **Android 8.0 ou superior**. Como o APK é
distribuído fora da Play Store, o Android pode pedir confirmação para
instalar de fonte desconhecida.

Recomendado jogar de fone de ouvido, para o som do jogo não disparar o
microfone — e para ninguém ouvir você tentando não rir.

## Privacidade do microfone

O jogo mede apenas o **volume** do som, localmente, no próprio aparelho.
A voz nunca é gravada, armazenada ou enviada. No multiplayer, só o nível
de volume do barulho trafega pela rede local, nunca o áudio.

## Compilando

O projeto é Android nativo em Java com OpenGL ES 2.0, sem Gradle e sem
dependências. Requer JDK 17 e Android SDK (build-tools 34 e plataforma
android-34):

```sh
export JAVA_HOME=/caminho/do/jdk-17
export BUILD_TOOLS=/caminho/do/sdk/build-tools/34.0.0
export ANDROID_JAR=/caminho/do/sdk/platforms/android-34/android.jar
./build.sh
```

O script gera uma chave de assinatura local na primeira compilação
(fora do repositório) e produz o APK assinado. Testes do núcleo:
`./run_tests.sh`.

## Créditos e licenças dos assets

Modelos 3D e sons de terceiros são **CC0 (domínio público)**, com origem
verificada e registrada em [CREDITOS.md](CREDITOS.md): Kenney Furniture
Kit e Prototype Kit, Mint Playground Equipment e sons do Kenney e do
OpenGameArt. A entidade, a casa, a trilha do menu e os demais sons
sintéticos são originais do projeto.

## Licença

Código sob licença [MIT](LICENSE).
