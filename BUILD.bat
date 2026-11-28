@echo off
chcp 65001 >nul
echo Собираю мод... Первый раз это может занять 5-10 минут.
call gradlew.bat build
if errorlevel 1 (
  echo.
  echo ОШИБКА! Скопируй текст выше и отправь Claude.
  pause
  exit /b 1
)
copy /Y build\libs\friendmod-1.0.0.jar friendmod-1.0.0.jar >nul
echo.
echo ГОТОВО! Файл friendmod-1.0.0.jar лежит в этой папке.
echo Положи его в папку .minecraft\mods вместе с Fabric API.
pause
