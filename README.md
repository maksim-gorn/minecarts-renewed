# Minecarts Renewed

Мод для Minecraft 26.3 и Fabric. В обычном режиме вагонеток он позволяет собирать составы из ванильных вагонов, включая вагонетки с печкой.

## Установка и игра

1. Установите Fabric Loader и Fabric API для Minecraft 26.3. Для сборки используется Java 25.
2. Положите `minecarts-renewed-1.0.0.jar` в папку `mods`. Для сетевой игры установите мод также на сервере. Используйте мир с обычным режимом вагонеток.
3. Возьмите железную цепь и нажмите ПКМ по двум стоящим вагонам. Между ними должно быть до двух блоков по непрерывной колее. Составы сцепляются свободными концами.
4. ПКМ ножницами по вагону снимает его сцепки и возвращает потраченные цепи.

## Сборка и проверка

- `.\gradlew.bat build` собирает JAR в `build/libs` и запускает серверные GameTest.
- `.\gradlew.bat runClientGameTest` запускает отдельный тестовый клиент. Скриншоты сохраняются в `build/run/clientGameTest/screenshots`.
- После принятия [Minecraft EULA](https://www.minecraft.net/en-us/eula) добавьте `-PacceptTestServerEula=true` к команде клиентского теста, чтобы проверить подключение к выделенному серверу на localhost. Loom применяет этот параметр к тестовой среде.
- [План разработки и результаты приёмки](docs/train-plan.md)

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.
