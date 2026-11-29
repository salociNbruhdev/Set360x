Unicode true
Target amd64-unicode
Name "Set360x"
Icon "set360x.ico"
UninstallIcon "set360x.ico"
OutFile "${SET360X_INSTALLER}"
InstallDir "$LOCALAPPDATA\Programs\Set360x"
RequestExecutionLevel user
ShowInstDetails show
ShowUninstDetails show

!include "MUI2.nsh"
!define MUI_ABORTWARNING
!define MUI_ICON "set360x.ico"
!define MUI_UNICON "set360x.ico"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "PortugueseBR"

!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\Set360x"

Function .onInit
  SetShellVarContext current
  SetRegView 64
FunctionEnd

Function un.onInit
  SetShellVarContext current
  SetRegView 64
FunctionEnd

Section "Set360x"
  FindWindow $0 "SunAwtFrame" "Set360x"
  IntCmp $0 0 install
  MessageBox MB_OK|MB_ICONEXCLAMATION "Feche o Set360x antes de instalar esta versão."
  Abort
install:
  SetOutPath "$INSTDIR"
  File /r "${SET360X_PACKAGE}/*"
  WriteUninstaller "$INSTDIR\Desinstalar.exe"
  CreateDirectory "$SMPROGRAMS\Set360x"
  CreateShortCut "$SMPROGRAMS\Set360x\Set360x.lnk" "$INSTDIR\Set360x.exe"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "Set360x"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${SET360X_VERSION}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\Set360x.exe"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "Publisher" "Set360x"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Desinstalar.exe"'
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  FindWindow $0 "SunAwtFrame" "Set360x"
  IntCmp $0 0 remove
  MessageBox MB_OK|MB_ICONEXCLAMATION "Feche o Set360x antes de desinstalar."
  Abort
remove:
  Delete "$SMPROGRAMS\Set360x\Set360x.lnk"
  RMDir "$SMPROGRAMS\Set360x"
  DeleteRegKey HKCU "${UNINSTALL_KEY}"
  Delete "$INSTDIR\Set360x.exe"
  Delete "$INSTDIR\Desinstalar.exe"
  Delete "$INSTDIR\LEIA-ME.txt"
  Delete "$INSTDIR\NOTICE-iso2god-rs.txt"
  Delete "$INSTDIR\NOTICE-NSIS.txt"
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  RMDir "$INSTDIR"
SectionEnd
