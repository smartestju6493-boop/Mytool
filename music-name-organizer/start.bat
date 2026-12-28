@echo off
title Music organizer
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0app\app.ps1"
if errorlevel 1 pause
