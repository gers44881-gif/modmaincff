@echo off
chcp 65001 >nul
echo Запускаю Minecraft с модом для теста... Первый раз долго.
call gradlew.bat runClient
pause
