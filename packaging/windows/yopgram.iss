; One x64 setup executable for Windows 10 and Windows 11.
; ARM64 Windows 11 may run the x64 client through OS emulation.
#ifndef BuildDir
  #define BuildDir "..\..\out\Release"
#endif
#ifndef OutputDir
  #define OutputDir "..\output"
#endif
#ifndef AppVersion
  #define AppVersion "7.5.1"
#endif

[Setup]
AppId={{98AC8E38-08F5-4D2C-9726-430773CA481D}
AppName=Yopgram Desktop
AppVersion={#AppVersion}
AppPublisher=Yopgram contributors
AppPublisherURL=https://github.com/mcchopik/yopgram
DefaultDirName={localappdata}\Programs\Yopgram Desktop
DefaultGroupName=Yopgram Desktop
PrivilegesRequired=lowest
MinVersion=10.0
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename=Yopgram-Desktop-{#AppVersion}-Windows-Setup
SetupIconFile=..\..\Telegram\Resources\art\icon256.ico
UninstallDisplayIcon={app}\Telegram.exe
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
Name: "russian"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "ukrainian"; MessagesFile: "compiler:Languages\Ukrainian.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; Flags: unchecked

[Files]
Source: "{#BuildDir}\Telegram.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#BuildDir}\modules\*"; DestDir: "{app}\modules"; Flags: ignoreversion recursesubdirs createallsubdirs skipifsourcedoesntexist
Source: "..\..\LICENSE"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\..\README_YOPGRAM.md"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\Yopgram Desktop"; Filename: "{app}\Telegram.exe"
Name: "{userdesktop}\Yopgram Desktop"; Filename: "{app}\Telegram.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\Telegram.exe"; Description: "{cm:LaunchProgram,Yopgram Desktop}"; Flags: nowait postinstall skipifsilent
