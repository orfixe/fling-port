; Flingport for Windows — setup (Inno Setup 6). Built by windows\build.ps1 after PyInstaller:
;   ISCC /DAppVersion=<ver> /DSourceDir=<build\windows\out\Fling> /DOutDir=<dist> windows\fling.iss
; Per-user install, no admin rights: %LOCALAPPDATA%\Programs\Fling. Settings in %APPDATA%\Fling
; stay when Flingport is uninstalled.

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef SourceDir
  #define SourceDir "..\build\windows\out\Fling"
#endif
#ifndef OutDir
  #define OutDir "..\dist"
#endif

[Setup]
AppId={{6F1C2B9E-6A3D-4C1F-9E57-3B1F7C0D2A61}
AppName=Flingport
AppVersion={#AppVersion}
AppVerName=Flingport {#AppVersion}
AppPublisher=Flingport for Windows (port by orfixe)
AppCopyright=(c) 2026 orfixe and the Fling port contributors. Fling by Damion Rashford and Tatiana.
AppPublisherURL=https://github.com/orfixe/fling-port
AppSupportURL=https://github.com/orfixe/fling-port/issues
DefaultDirName={localappdata}\Programs\Fling
DisableProgramGroupPage=yes
DisableDirPage=auto
PrivilegesRequired=lowest
OutputDir={#OutDir}
OutputBaseFilename=Fling-Setup-{#AppVersion}
SetupIconFile={#SourceDir}\..\..\fling.ico
UninstallDisplayIcon={app}\Fling.exe
UninstallDisplayName=Flingport
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
; a running Flingport is closed for the update and started again afterwards
CloseApplications=force
RestartApplications=no
ChangesEnvironment=yes

[Languages]
Name: "ru"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
ru.DesktopIcon=Значок на рабочем столе
ru.Autostart=Запускать вместе с Windows
ru.ApkMenu=Пункт «Установить на ТВ (Flingport)» в меню .apk-файлов
ru.FlingCommand=Команда fling в терминале
ru.InstallOnTv=Установить на ТВ (Flingport)
ru.LaunchFling=Запустить Flingport
ru.SendToTv=Flingport — на ТВ
en.DesktopIcon=Desktop icon
en.Autostart=Start with Windows
en.ApkMenu="Install on TV (Flingport)" in the menu of .apk files
en.FlingCommand=The fling command in the terminal
en.InstallOnTv=Install on TV (Flingport)
en.LaunchFling=Start Flingport
en.SendToTv=Flingport - to the TV

[Tasks]
Name: "desktopicon"; Description: "{cm:DesktopIcon}"; Flags: unchecked
Name: "autostart"; Description: "{cm:Autostart}"
Name: "apkmenu"; Description: "{cm:ApkMenu}"
Name: "flingcmd"; Description: "{cm:FlingCommand}"

[InstallDelete]
; leftovers of an older build in the same folder
Type: filesandordirs; Name: "{app}\_internal"
; older builds left the extension of every past version here; fling-guard counts a file that
; isn't in the signed list as tampering and closed Flingport 0.5.3 for it — start the folder afresh
Type: filesandordirs; Name: "{app}\extension"
; shortcuts under the old name (until 0.8.8 the app was called Fling)
Type: files; Name: "{userprograms}\Fling.lnk"
Type: files; Name: "{userdesktop}\Fling.lnk"
Type: files; Name: "{usersendto}\Fling — на ТВ.lnk"
Type: files; Name: "{usersendto}\Fling - to the TV.lnk"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{userprograms}\Flingport"; Filename: "{app}\Fling.exe"; Parameters: "show"; WorkingDir: "{app}"
Name: "{userdesktop}\Flingport"; Filename: "{app}\Fling.exe"; Parameters: "show"; WorkingDir: "{app}"; Tasks: desktopicon
; Explorer: right-click any files -> Send to -> Flingport (installs APKs, plays media, copies the rest)
Name: "{usersendto}\{cm:SendToTv}"; Filename: "{app}\Fling.exe"; Parameters: "send"; WorkingDir: "{app}"

[Registry]
; Start with Windows (Flingport's own tray switch writes the same value)
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Fling"; \
  ValueData: """{app}\Fling.exe"" tray"; Tasks: autostart; Flags: uninsdeletevalue
; Explorer: right-click an .apk -> Install on TV
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.apk\shell\FlingInstallApk"; Tasks: apkmenu; \
  Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.apk\shell\FlingInstallApk"; ValueType: string; \
  ValueName: "MUIVerb"; ValueData: "{cm:InstallOnTv}"; Tasks: apkmenu
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.apk\shell\FlingInstallApk"; ValueType: string; \
  ValueName: "Icon"; ValueData: "{app}\Fling.exe,0"; Tasks: apkmenu
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.apk\shell\FlingInstallApk\command"; \
  ValueType: string; ValueName: ""; ValueData: """{app}\Fling.exe"" install-apk ""%1"""; Tasks: apkmenu
; `fling` command: the install folder on the user's PATH
Root: HKCU; Subkey: "Environment"; ValueType: expandsz; ValueName: "Path"; ValueData: "{olddata};{app}"; \
  Tasks: flingcmd; Check: NeedsAddPath(ExpandConstant('{app}'))

[Run]
Filename: "{app}\Fling.exe"; Parameters: "show"; Description: "{cm:LaunchFling}"; \
  Flags: nowait postinstall skipifsilent
; an automatic update (fling_update runs this setup with /VERYSILENT /relaunch=1): Flingport closed
; itself for it, so start it again, quietly in the tray
Filename: "{app}\Fling.exe"; Parameters: "tray"; Flags: nowait; Check: RelaunchAfterUpdate

[UninstallRun]
; ask a running Flingport to quit before its files go
Filename: "{app}\Fling.exe"; Parameters: "quit"; Flags: runhidden waituntilterminated; RunOnceId: "QuitFling"
Filename: "{sys}\reg.exe"; Parameters: "delete HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v Fling /f"; \
  Flags: runhidden; RunOnceId: "DropAutostart"

[Code]
function RelaunchAfterUpdate: Boolean;
begin
  Result := WizardSilent and (ExpandConstant('{param:relaunch|0}') = '1');
end;

{ Before the files are replaced: ask a running Flingport to quit (it closes its remote session and
  its helpers), then stop the adb server running from this install — it outlives Flingport and
  held the setup up ~30 s in Restart Manager's forced shutdown. Only Flingport's own adb: an
  Android SDK adb (Android Studio) on the same port is left alone, so no `adb kill-server`. }
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code, I: Integer;
  App, Ps: String;
begin
  Result := '';
  App := ExpandConstant('{app}');
  if not FileExists(App + '\Fling.exe') then
    exit;
  Exec(App + '\Fling.exe', 'quit', '', SW_HIDE, ewWaitUntilTerminated, Code);
  { exit 1 while a Flingport from this folder is still closing; its adb goes either way }
  Ps := 'Get-Process adb -ErrorAction SilentlyContinue | Where-Object { $_.Path -like ''' + App + '\*'' } | ' +
        'Stop-Process -Force; if (Get-Process Fling -ErrorAction SilentlyContinue | ' +
        'Where-Object { $_.Path -like ''' + App + '\*'' }) { exit 1 }';
  for I := 1 to 6 do
  begin
    Exec(ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'),
         '-NoProfile -NonInteractive -Command "' + Ps + '"', '', SW_HIDE, ewWaitUntilTerminated, Code);
    if Code = 0 then
      break;
    Sleep(500);
  end;
end;

function NeedsAddPath(Dir: string): Boolean;
var
  Path: string;
begin
  if not RegQueryStringValue(HKEY_CURRENT_USER, 'Environment', 'Path', Path) then
  begin
    Result := True;
    exit;
  end;
  Result := Pos(';' + Uppercase(Dir) + ';', ';' + Uppercase(Path) + ';') = 0;
end;

procedure RemoveFromPath(Dir: string);
var
  Path: string;
  P: Integer;
begin
  if not RegQueryStringValue(HKEY_CURRENT_USER, 'Environment', 'Path', Path) then
    exit;
  P := Pos(';' + Uppercase(Dir) + ';', ';' + Uppercase(Path) + ';');
  if P = 0 then
    exit;
  { P points into ';' + Path + ';' — in Path itself the entry starts at P, its ';' before it at P - 1 }
  if P = 1 then
    Delete(Path, 1, Length(Dir) + 1)        { first entry: "Dir;" }
  else
    Delete(Path, P - 1, Length(Dir) + 1);   { later entry: ";Dir" }
  RegWriteExpandStringValue(HKEY_CURRENT_USER, 'Environment', 'Path', Path);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
    RemoveFromPath(ExpandConstant('{app}'));
end;
