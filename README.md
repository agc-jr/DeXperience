<p align="center"><img src="docs/icone.png" width="128" alt="Ícone do DeXperience"></p>

<h1 align="center">DeXperience</h1>

<p align="center"><b>Ligou o celular na TV? Escolha o que fazer, com o controle na mão.</b></p>

---

O **DeXperience** traz para o **Samsung DeX** uma ideia útil do **Motorola Ready For**: quando você conecta o celular a uma TV ou monitor, aparece na hora uma tela perguntando o que você quer fazer. Você não cai direto numa área de trabalho que pede mouse e teclado.

Ele foi pensado e testado no **Galaxy S20 FE** (One UI 5.1, Android 13) ligado a um adaptador HDMI. Deve funcionar em outros Galaxy com DeX, mas não foi testado neles.

![A tela de escolha aberta no DeX](docs/escolha-no-dex.png)

## O que ele faz

Ao conectar a TV, ou ao ligar o DeX, abre uma tela com quatro opções:

| | Opção | O que acontece |
|---|---|---|
| 🎮 | **Jogar** | Seus jogos numa grade grande, pronta para o controle. Os jogos instalados entram sozinhos, e você pode adicionar ou tirar outros (emuladores, por exemplo). |
| 📺 | **Assistir** | Netflix, YouTube, Prime Video, Disney+, Globoplay, Max, Crunchyroll, Spotify, Twitch, Plex, Kodi e outros já vêm na lista, e dá para adicionar mais. |
| 💻 | **Trabalhar** | Sai da frente e deixa você na área de trabalho do DeX. |
| 📱 | **Espelhar** | Volta para a tela do celular espelhada na TV. |

Os apps abertos por ele no DeX já abrem **maximizados**, como numa TV, e não em janelinha. Os últimos que você abriu ficam no começo da lista.

## Controle, teclado e mouse

Foi feito para usar do sofá:

- **Controle:** direcional ou analógico para andar, **A** escolhe, **B** volta, **X/Y** mostra opções (por exemplo, tirar um app da lista), **L1/R1** troca entre Jogos e Assistir.
- **Teclado:** setas, Enter e Esc.
- **Mouse:** passar por cima seleciona, clicar abre.

## Instalação

1. Baixe o APK na página de [Releases](../../releases) e instale. Talvez seja preciso permitir a instalação de fontes desconhecidas.
2. Abra o DeXperience uma vez e vá em **Configurações**:
   - deixe ligado **Abrir sozinho ao conectar**;
   - dê a permissão **Aparecer sobre outros apps**, sem a qual o Android só deixa mostrar uma notificação;
   - tire o app da **otimização de bateria**, para a Samsung não fechar o vigia;
   - se quiser, adicione o botão do DeXperience ao **painel rápido**.
3. Conecte a TV.

### Opcional: abrir apps maximizados no DeX

O Android não deixa um app comum pedir que outro abra maximizado. Com uma permissão dada uma vez pelo computador (via [adb](https://developer.android.com/tools/adb)), o DeXperience consegue fazer isso:

```
adb shell pm grant br.neimar.centraldex android.permission.WRITE_SECURE_SETTINGS
```

Com ela, o app grava uma configuração do sistema que libera **só** essa função (`hidden_api_blacklist_exemptions`). Para desfazer:

```
adb shell settings delete global hidden_api_blacklist_exemptions
```

A mesma permissão também liga um recurso experimental em Configurações: **deixar a tela do celular no formato da TV ao espelhar**, como faz o Smart View.

## Limitações conhecidas

- **Nenhum app consegue ligar ou desligar o DeX sozinho.** "Trabalhar" e "Espelhar" mostram o caminho: o botão DeX no painel rápido, ou "Sair do DeX" no menu de apps do DeX.
- **O Netflix abre em janela** mesmo assim, porque ele se reabre sozinho por uma tela intermediária. Maximize uma vez na mão.
- Apps sem suporte a controle continuam sem suporte; o DeXperience só ajuda a chegar até eles.
- No One UI 5 o DeX desenha numa tela virtual própria ("Desktop", normalmente #2) por cima da tela HDMI. O app procura essa tela; em outras versões do One UI isso pode mudar.

## Compilar

Precisa do Android SDK (API 35) e JDK 17, por exemplo o que vem com o Android Studio.

```
./gradlew assembleRelease
```

O APK sai em `app/build/outputs/apk/release/`. O projeto não usa nenhuma biblioteca externa: é Java puro com a API do Android, e as telas são montadas em código.

## Por dentro

| Arquivo | Papel |
|---|---|
| `WatchService` | Serviço em primeiro plano que percebe a TV e o DeX (telas conectadas e o aviso `ENTER_KNOX_DESKTOP_MODE`) e abre a escolha. |
| `Dex` | Detecta o DeX, acha a tela da área de trabalho e abre apps nela, maximizados. |
| `ChooserActivity` | A tela das quatro opções. |
| `AppGridActivity` / `PickerActivity` | As grades de Jogos e Assistir, e a de adicionar apps. |
| `BaseActivity` / `Ui` | Navegação por controle, tamanho para TV e o visual. |
| `ScreenFit` | Experimental: tela do celular no formato da TV ao espelhar. |

---

Projeto pessoal, feito por diversão para resolver um problema meu. Não tem ligação com a Samsung nem com a Motorola. "Samsung DeX", "Galaxy" e "Ready For" são marcas dos seus donos.

## Licença

[MIT](LICENSE).
