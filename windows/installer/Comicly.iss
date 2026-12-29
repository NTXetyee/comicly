; Comicly's setup program (Inno Setup 6). One page with "Install", no choices; Windows' "Installed apps" removes it.
;   iscc /DSource=<published folder> /DArch=x64 [/DVersion=1.2.0] [/O<folder>] Comicly.iss
; What only Comicly knows (closing itself, notifications, the library) it does itself: Services/Uninstall.cs.
#ifndef Source
  #error Source: the folder with the published Comicly.exe
#endif
#ifndef Arch
  #define Arch "x64"
#endif
#ifndef Version
  #define Version GetStringFileInfo(AddBackslash(Source) + "Comicly.exe", "ProductVersion")
  #if Pos("+", Version) > 0
    #define Version Copy(Version, 1, Pos("+", Version) - 1)
  #endif
#endif
; 1.2.0 is called v1.2, 1.2.1 stays.
#if Copy(Version, Len(Version) - 1) == ".0"
  #define Short Copy(Version, 1, Len(Version) - 2)
#else
  #define Short Version
#endif

[Setup]
; Never change the AppId: updates and the uninstaller find Comicly by it.
AppId={{6E5B0C1A-7C0D-4B52-9C1F-6B9C0E6B7A31}
AppName=Comicly
AppVersion={#Version}
AppVerName=Comicly {#Short}
AppPublisher=Comicly
AppPublisherURL=https://github.com/NTXetyee/comicly
AppSupportURL=https://github.com/NTXetyee/comicly/issues
VersionInfoVersion={#Version}
DefaultDirName={autopf}\Comicly
PrivilegesRequired=admin
MinVersion=10.0.17763
#if Arch == "arm64"
ArchitecturesAllowed=arm64
ArchitecturesInstallIn64BitMode=arm64
#else
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
#endif
DisableWelcomePage=yes
DisableDirPage=yes
DisableProgramGroupPage=yes
AlwaysShowDirOnReadyPage=no
; Comicly closes itself (below), so Windows doesn't have to ask.
CloseApplications=no
RestartApplications=no
UninstallDisplayName=Comicly
UninstallDisplayIcon={app}\Comicly.exe
SetupIconFile=..\Comicly\Assets\Comicly.ico
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
OutputBaseFilename=Comicly-Setup-v{#Short}-{#Arch}

[Messages]
ReadyLabel1=Comicly {#Short} is ready to install.
ReadyLabel2b=Click Install to put Comicly in Program Files, with a shortcut on your desktop. A library you already have stays as it is.
FinishedHeadingLabel=Comicly is installed
FinishedLabel=You find it on your desktop and in the Start menu.
FinishedLabelNoIcons=You find it on your desktop and in the Start menu.
ClickFinish=

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Comicly"; Filename: "{app}\Comicly.exe"
; Only with the first install: a shortcut the reader deleted doesn't come back with an update.
Name: "{autodesktop}\Comicly"; Filename: "{app}\Comicly.exe"; Check: IsNew

[Run]
Filename: "{app}\Comicly.exe"; Description: "Open Comicly"; Flags: postinstall nowait skipifsilent

[Code]
const
  UninstallKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{6E5B0C1A-7C0D-4B52-9C1F-6B9C0E6B7A31}_is1';

var
  WasInstalled, Asked, DeleteData, DataLeft: Boolean;

function IsNew: Boolean;
begin
  Result := not WasInstalled;
end;

function InitializeSetup: Boolean;
begin
  WasInstalled := RegKeyExists(HKLM, UninstallKey);
  Result := True;
end;

// Installing or updating ------------------------------------------------------------------------

procedure CurPageChanged(CurPageID: Integer);
begin
  if not WasInstalled then
    Exit;
  if CurPageID = wpReady then
    WizardForm.ReadyLabel.Caption := 'Click Install to update Comicly. It closes if it is open, and your library stays as it is.';
  if CurPageID = wpFinished then begin
    WizardForm.FinishedHeadingLabel.Caption := 'Comicly is up to date';
    WizardForm.FinishedLabel.Caption := 'This is Comicly {#Short}.';
  end;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Result := '';
  if FileExists(ExpandConstant('{app}\Comicly.exe')) then
    Exec(ExpandConstant('{app}\Comicly.exe'), '--close', '', SW_HIDE, ewWaitUntilTerminated, Code);
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  // Windows' "Uninstall" opens our one question instead of the standard "Are you sure?".
  if CurStep = ssPostInstall then
    RegWriteStringValue(HKLM, UninstallKey, 'UninstallString', '"' + ExpandConstant('{uninstallexe}') + '" /SILENT /ASK');
end;

// Uninstalling ----------------------------------------------------------------------------------

function HasParam(Name: String): Boolean;
var
  I: Integer;
begin
  Result := False;
  for I := 1 to ParamCount do
    if CompareText(ParamStr(I), Name) = 0 then
      Result := True;
end;

function AskReader: Boolean;
var
  Form: TSetupForm;
  Title, Text: TNewStaticText;
  Inner: Integer;
  Box: TNewCheckBox;
  Yes, No: TNewButton;
begin
  Form := CreateCustomForm(ScaleX(440), ScaleY(190), False, True);
  try
    Form.Caption := 'Uninstall Comicly';
    Form.Position := poScreenCenter;
    Inner := Form.ClientWidth - ScaleX(40);

    Title := TNewStaticText.Create(Form);
    Title.Parent := Form;
    Title.SetBounds(ScaleX(20), ScaleY(18), Inner, ScaleY(24));
    Title.Font.Size := 12;
    Title.Caption := 'Uninstall Comicly?';

    Text := TNewStaticText.Create(Form);
    Text.Parent := Form;
    Text.AutoSize := False;
    Text.WordWrap := True;
    Text.SetBounds(ScaleX(20), ScaleY(50), Inner, ScaleY(34));
    Text.Caption := 'Your library stays on this PC for the next time, unless you tick the box. Backups in your Documents always stay.';

    Box := TNewCheckBox.Create(Form);
    Box.Parent := Form;
    Box.SetBounds(ScaleX(20), ScaleY(94), Inner, ScaleY(20));
    Box.Caption := 'Also delete my library, tracker sign-ins and downloads';

    Text := TNewStaticText.Create(Form);
    Text.Parent := Form;
    Text.SetBounds(ScaleX(38), ScaleY(115), Inner - ScaleX(18), ScaleY(18));
    Text.Caption := 'This can''t be undone.';

    Yes := TNewButton.Create(Form);
    Yes.Parent := Form;
    Yes.SetBounds(Form.ClientWidth - ScaleX(196), ScaleY(148), ScaleX(84), ScaleY(26));
    Yes.Caption := 'Uninstall';
    Yes.ModalResult := mrOk;

    No := TNewButton.Create(Form);
    No.Parent := Form;
    No.SetBounds(Form.ClientWidth - ScaleX(104), ScaleY(148), ScaleX(84), ScaleY(26));
    No.Caption := 'Cancel';
    No.ModalResult := mrCancel;
    No.Cancel := True;
    No.Default := True;
    Form.ActiveControl := No;

    Result := Form.ShowModal = mrOk;
    DeleteData := Box.Checked;
  finally
    Form.Free;
  end;
end;

function InitializeUninstall: Boolean;
begin
  Asked := HasParam('/ASK') or not UninstallSilent;
  DeleteData := HasParam('/DELETEDATA');
  Result := not Asked or AskReader;
end;

procedure CleanUp;
var
  Params: String;
  Code: Integer;
begin
  Params := '--clean-up';
  if DeleteData then
    Params := Params + ' --data';
  if not Exec(ExpandConstant('{app}\Comicly.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, Code) then
    Code := 1;
  DataLeft := DeleteData and (Code <> 0);
end;

procedure SayDone;
var
  Text: String;
begin
  Text := 'Comicly is uninstalled.';
  if DataLeft then
    Text := Text + #13#10#13#10 + 'Some of your data couldn''t be deleted. Look in ' + ExpandConstant('{localappdata}') + '\Comicly and in your downloads folder.'
  else if not DeleteData then
    Text := Text + ' Your library is still on this PC.';
  if DeleteData and DirExists(ExpandConstant('{userdocs}\Comicly\Backups')) then
    Text := Text + #13#10#13#10 + 'Your backups are still in Documents\Comicly\Backups.';
  MsgBox(Text, mbInformation, MB_OK or MB_SETFOREGROUND);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
    CleanUp;
  if (CurUninstallStep = usDone) and Asked and UninstallSilent then
    SayDone;
end;
