; Comicly's setup program (Inno Setup 6). One page with "Install", no choices; Windows' "Installed apps" removes it.
;   iscc /DSource=<published folder> /DArch=x64 [/DVersion=1.2.0] [/O<folder>] Comicly.iss
; It speaks Windows' language: Turkish, else English. Saved as UTF-8 with a BOM for the Turkish letters.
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
; No question about the language: always the one Windows is in, also when an update comes after Windows changed its.
ShowLanguageDialog=no
LanguageDetectionMethod=uilanguage
UsePreviousLanguage=no

[Languages]
; The first one is for every other language.
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "tr"; MessagesFile: "compiler:Languages\Turkish.isl"

[Messages]
ReadyLabel1=Comicly {#Short} is ready to install.
ReadyLabel2b=Click Install to put Comicly in Program Files, with a shortcut on your desktop. A library you already have stays as it is.
FinishedHeadingLabel=Comicly is installed
FinishedLabel=You find it on your desktop and in the Start menu.
FinishedLabelNoIcons=You find it on your desktop and in the Start menu.
ClickFinish=
tr.ReadyLabel1=Comicly {#Short} kurulmaya hazır.
tr.ReadyLabel2b=Kur'a bas: Comicly, Program Files klasörüne kurulur ve masaüstüne bir kısayol gelir. Zaten bir kitaplığın varsa olduğu gibi kalır.
tr.FinishedHeadingLabel=Comicly kuruldu
tr.FinishedLabel=Masaüstünde ve Başlat menüsünde bulabilirsin.
tr.FinishedLabelNoIcons=Masaüstünde ve Başlat menüsünde bulabilirsin.

[CustomMessages]
en.OpenComicly=Open Comicly
tr.OpenComicly=Comicly'yi aç
en.UpdateReady=Click Install to update Comicly. It closes if it is open, and your library stays as it is.
tr.UpdateReady=Comicly'yi güncellemek için Kur'a bas. Açıksa kapanır, kitaplığın olduğu gibi kalır.
en.UpdatedTitle=Comicly is up to date
tr.UpdatedTitle=Comicly güncel
en.UpdatedText=This is Comicly {#Short}.
tr.UpdatedText=Bu, Comicly {#Short}.
en.RemoveCaption=Uninstall Comicly
tr.RemoveCaption=Comicly'yi kaldır
en.RemoveTitle=Uninstall Comicly?
tr.RemoveTitle=Comicly kaldırılsın mı?
en.RemoveText=Your library stays on this PC for the next time, unless you tick the box. Backups in your Documents always stay.
tr.RemoveText=Kutuyu işaretlemezsen kitaplığın bir dahaki sefer için bu bilgisayarda kalır. Belgeler'deki yedeklerin her zaman kalır.
en.RemoveData=Also delete my library, tracker sign-ins and downloads
tr.RemoveData=Kitaplığımı, takip oturumlarımı ve indirdiklerimi de sil
en.NoUndo=This can't be undone.
tr.NoUndo=Bu geri alınamaz.
en.RemoveButton=Uninstall
tr.RemoveButton=Kaldır
en.CancelButton=Cancel
tr.CancelButton=İptal
en.Removed=Comicly is uninstalled.
tr.Removed=Comicly kaldırıldı.
en.DataLeft=Some of your data couldn't be deleted. Look in %1 and in your downloads folder.
tr.DataLeft=Verilerinin bir kısmı silinemedi. %1 klasörüne ve indirme klasörüne bak.
en.LibraryStays=Your library is still on this PC.
tr.LibraryStays=Kitaplığın hâlâ bu bilgisayarda.
en.BackupsStay=Your backups are still in Documents\Comicly\Backups.
tr.BackupsStay=Yedeklerin hâlâ Belgeler\Comicly\Backups klasöründe.

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Comicly"; Filename: "{app}\Comicly.exe"
; Only with the first install: a shortcut the reader deleted doesn't come back with an update.
Name: "{autodesktop}\Comicly"; Filename: "{app}\Comicly.exe"; Check: IsNew

[Run]
Filename: "{app}\Comicly.exe"; Description: "{cm:OpenComicly}"; Flags: postinstall nowait skipifsilent
; Comicly updates itself with /SILENT /UPDATE and opens again, as the reader and not as the administrator.
Filename: "{app}\Comicly.exe"; Flags: nowait runasoriginaluser; Check: IsUpdate

[Code]
const
  UninstallKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{6E5B0C1A-7C0D-4B52-9C1F-6B9C0E6B7A31}_is1';

var
  WasInstalled, Asked, DeleteData, DataLeft: Boolean;

function IsNew: Boolean;
begin
  Result := not WasInstalled;
end;

function HasParam(Name: String): Boolean;
var
  I: Integer;
begin
  Result := False;
  for I := 1 to ParamCount do
    if CompareText(ParamStr(I), Name) = 0 then
      Result := True;
end;

function IsUpdate: Boolean;
begin
  Result := WizardSilent and HasParam('/UPDATE');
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
    WizardForm.ReadyLabel.Caption := CustomMessage('UpdateReady');
  if CurPageID = wpFinished then begin
    WizardForm.FinishedHeadingLabel.Caption := CustomMessage('UpdatedTitle');
    WizardForm.FinishedLabel.Caption := CustomMessage('UpdatedText');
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
    Form.Caption := CustomMessage('RemoveCaption');
    Form.Position := poScreenCenter;
    Inner := Form.ClientWidth - ScaleX(40);

    Title := TNewStaticText.Create(Form);
    Title.Parent := Form;
    Title.SetBounds(ScaleX(20), ScaleY(18), Inner, ScaleY(24));
    Title.Font.Size := 12;
    Title.Caption := CustomMessage('RemoveTitle');

    Text := TNewStaticText.Create(Form);
    Text.Parent := Form;
    Text.AutoSize := False;
    Text.WordWrap := True;
    Text.SetBounds(ScaleX(20), ScaleY(50), Inner, ScaleY(34));
    Text.Caption := CustomMessage('RemoveText');

    Box := TNewCheckBox.Create(Form);
    Box.Parent := Form;
    Box.SetBounds(ScaleX(20), ScaleY(94), Inner, ScaleY(20));
    Box.Caption := CustomMessage('RemoveData');

    Text := TNewStaticText.Create(Form);
    Text.Parent := Form;
    Text.SetBounds(ScaleX(38), ScaleY(115), Inner - ScaleX(18), ScaleY(18));
    Text.Caption := CustomMessage('NoUndo');

    Yes := TNewButton.Create(Form);
    Yes.Parent := Form;
    Yes.SetBounds(Form.ClientWidth - ScaleX(196), ScaleY(148), ScaleX(84), ScaleY(26));
    Yes.Caption := CustomMessage('RemoveButton');
    Yes.ModalResult := mrOk;

    No := TNewButton.Create(Form);
    No.Parent := Form;
    No.SetBounds(Form.ClientWidth - ScaleX(104), ScaleY(148), ScaleX(84), ScaleY(26));
    No.Caption := CustomMessage('CancelButton');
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
  Text := CustomMessage('Removed');
  if DataLeft then
    Text := Text + #13#10#13#10 + FmtMessage(CustomMessage('DataLeft'), [ExpandConstant('{localappdata}') + '\Comicly'])
  else if not DeleteData then
    Text := Text + ' ' + CustomMessage('LibraryStays');
  if DeleteData and DirExists(ExpandConstant('{userdocs}\Comicly\Backups')) then
    Text := Text + #13#10#13#10 + CustomMessage('BackupsStay');
  MsgBox(Text, mbInformation, MB_OK or MB_SETFOREGROUND);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
    CleanUp;
  if (CurUninstallStep = usDone) and Asked and UninstallSilent then
    SayDone;
end;
