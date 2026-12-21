@echo off
chcp 65001 >nul
setlocal EnableExtensions
title 이미지 편집기
cd /d "%~dp0"

rem 1) Node.js 확인 (Vite 8에는 20.19 이상 또는 22.12 이상이 필요)
where node >nul 2>nul
if errorlevel 1 goto :nonode
node -e "const [a,b]=process.versions.node.split('.').map(Number);process.exit(a>22||(a===22&&b>=12)||(a===20&&b>=19)?0:1)" >nul 2>nul
if errorlevel 1 goto :oldnode

rem 2) 처음 실행했거나 업데이트로 부품 목록이 바뀌었으면 설치
fc /b "package-lock.json" "node_modules\.installed-lock" >nul 2>nul
if errorlevel 1 (
  echo.
  echo   필요한 부품을 설치해요. 처음에는 1~2분 걸릴 수 있어요...
  echo.
  call npm install --no-audit --no-fund
  if errorlevel 1 goto :fail
  copy /y "package-lock.json" "node_modules\.installed-lock" >nul
)

rem 3) 최신 코드로 빌드
echo   준비하는 중...
call npx vite build --logLevel warn
if errorlevel 1 goto :fail

rem 4) 이 PC 안에서만 열리는 서버를 띄우고 브라우저 열기
echo.
echo   브라우저에서 이미지 편집기가 열려요.
echo   다 쓰면 이 창을 닫으세요.
echo.
call npx vite preview --port 4173 --open
goto :done

:nonode
echo.
echo   Node.js를 찾지 못했어요. 아래 방법 중 하나로 설치한 뒤 이 파일을 다시 실행해 주세요.
echo.
echo     1) https://nodejs.org 에서 LTS 버전을 내려받아 설치
echo     2) 명령 프롬프트에서:  winget install OpenJS.NodeJS.LTS
echo.
echo   설치 후에는 이 창을 닫고 새로 실행해야 인식돼요.
echo.
pause
exit /b 1

:oldnode
echo.
echo   Node.js 버전이 너무 낮아요. 지금 버전:
node -v
echo   20.19 이상 또는 22.12 이상이 필요해요. https://nodejs.org 에서 LTS 버전으로 업데이트해 주세요.
echo.
pause
exit /b 1

:fail
echo.
echo   문제가 생겼어요. 위에 나온 메시지를 확인해 주세요.
echo   인터넷 연결을 확인하거나, node_modules 폴더를 지우고 다시 실행해 보세요.
echo.
pause
exit /b 1

:done
endlocal
