@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if /i "%~1"=="--rebuild" goto build
if not exist "server\build\local-runtime\server-*.jar" goto build
if not exist "desktop\build\local-runtime\desktop-*.jar" goto build
if exist "build\rag-runtime.ready" goto launch
:build
if exist "build\rag-runtime.ready" del /q "build\rag-runtime.ready"
echo Preparing Local Chat RAG. Please wait for Gradle to exit.
call gradlew.bat --no-daemon --max-workers=1 "-Pkotlin.incremental=false" "-Pkotlin.compiler.execution.strategy=in-process" :server:stageLocalRuntime :desktop:stageLocalRuntime
if errorlevel 1 goto failed
if not exist build mkdir build
>build\rag-runtime.ready echo ready
:launch
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File "%~dp0Start-LocalChatRAG.ps1"
if errorlevel 1 goto failed
exit /b 0
:failed
echo Launch failed. See the message above.
pause
exit /b 1
