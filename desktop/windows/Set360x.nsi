Unicode true
Target amd64-unicode
Name "Set360x"
Icon "set360x.ico"
OutFile "${SET360X_LAUNCHER}"
RequestExecutionLevel user
SilentInstall silent

Section
  IfFileExists "$EXEDIR\runtime\bin\javaw.exe" 0 failed
  IfFileExists "$EXEDIR\app\set360x.jar" 0 failed
  SetOutPath "$EXEDIR"
  ClearErrors
  Exec '"$EXEDIR\runtime\bin\javaw.exe" -Dfile.encoding=UTF-8 -jar "$EXEDIR\app\set360x.jar"'
  IfErrors failed
  Goto done
failed:
  MessageBox MB_OK|MB_ICONSTOP "Não foi possível abrir o Set360x. Extraia todo o ZIP antes de abrir o aplicativo."
  SetErrorLevel 1
done:
SectionEnd
