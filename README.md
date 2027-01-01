# Kairo Launcher

Launcher minimalista para Android, em texto simples, com bloqueio de sites adultos, vídeos curtos e apps que distraem. É um fork do [Olauncher](https://github.com/tanujnotes/Olauncher), de [tanujnotes](https://github.com/tanujnotes), feito para uso pessoal.

Não é um produto do Olauncher nem tem apoio do autor original.

## O que ele faz

**Bloqueio geral**
- Bloqueia sites adultos pela barra de endereço do navegador e por DNS privado.
- Apps bloqueados, sites e palavras escolhidos por você.
- Horários por dia da semana.
- Botão de emergência (15, 30 ou 60 minutos, sem cancelamento).
- Para desligar, é preciso um código anotado em papel, ou esperar 48 horas.
- Pausa antes de abrir um app, feeds bloqueados no navegador e o seu motivo para ter ligado o bloqueio.

**Vídeos curtos (Reels)**
- Bloquear tudo, limite por dia ou liberar por intervalo, com proteção opcional por código.

**Rotina**
- Horário de dormir, manhã sem celular, tela cinza e lembrete de pausa.
- Tarefas, frases e hábitos na tela inicial.
- Resumo da semana, sequência e metas.
- Exportar e restaurar ajustes.

O serviço de acessibilidade lê a barra de endereço e a tela dos apps vigiados para aplicar os bloqueios. Nada disso é gravado ou enviado. O app usa a internet para baixar os papéis de parede e testar o filtro DNS. O arquivo `PRIVACY.md` é o do Olauncher original.

## Requisitos

- Android 7 ou mais novo para o launcher. O bloqueio precisa do Android 10 ou mais novo.
- Testado em um Moto G8 Plus.

## Compilar

Com JDK e Android SDK instalados:

```sh
./gradlew assembleRelease
```

Para o APK sair assinado, crie na raiz um `keystore.properties` com `storeFile`, `storePassword`, `keyAlias` e `keyPassword` apontando para a sua chave. Esse arquivo e a chave não fazem parte do repositório.

## Preparar o celular para o bloqueio

O bloqueio precisa que o app seja o administrador do aparelho (device owner), o que só se faz pelo computador, com `adb`. O Android só aceita isso em um aparelho sem contas cadastradas.

```sh
adb install app/build/outputs/apk/release/<arquivo>.apk
adb shell dpm set-device-owner app.olauncher.foco/app.olauncher.guard.GuardAdminReceiver
adb shell pm grant app.olauncher.foco android.permission.WRITE_SECURE_SETTINGS
```

**Atenção:** leia o código antes de usar em um celular principal. Para remover o administrador depois, use a opção dentro do próprio app com o bloqueio desligado. O identificador `app.olauncher.foco` foi mantido porque o administrador do aparelho depende dele e da mesma chave de assinatura.

## Limites conhecidos

- Um DNS seguro configurado no Firefox antes de ligar o bloqueio não é detectado. Coloque o Firefox em "Apps bloqueados".
- O fechamento de janelas flutuantes ainda não foi verificado no aparelho.

## Créditos e licença

- [Olauncher](https://github.com/tanujnotes/Olauncher), de tanujnotes: base deste launcher.
- [StevenBlack/hosts](https://github.com/StevenBlack/hosts) (MIT): lista de domínios bloqueados. Veja `app/LICENSE-MIT-StevenBlack-hosts.txt`.
- Componente sob Apache 2.0: veja `app/LICENSE-APACHE-dechainer.txt`.

Distribuído sob a [GNU GPL v3](LICENSE), a mesma licença do Olauncher.
