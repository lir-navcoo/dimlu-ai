@echo off
rem Dimlu 定时备份调度入口（Windows 任务计划调用本文件，R-1，2026-12-14 卜宕机）
rem 任务计划创建命令见 docs/deployment.md §12；日志落 outputs/backup-log/
"C:\Program Files\Git\bin\bash.exe" -lc "/d/Projects/dimlu-ai/dimlu-core/scripts/backup/scheduled-backup.sh"
