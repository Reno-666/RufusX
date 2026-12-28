//! Sinh tệp autounattend.xml chuẩn Rufus 4.16 cho bản RufusX Windows.

#[derive(Debug, Clone)]
pub struct WindowsExperienceOptions {
    pub enabled: bool,
    pub bypass_requirements: bool,
    pub bypass_msa: bool,
    pub disable_data_collection: bool,
    pub classic_context_menu: bool,
    pub local_username: String,
}

impl Default for WindowsExperienceOptions {
    fn default() -> Self {
        Self {
            enabled: true,
            bypass_requirements: true,
            bypass_msa: true,
            disable_data_collection: true,
            classic_context_menu: true,
            local_username: String::new(),
        }
    }
}

#[allow(dead_code)]
impl WindowsExperienceOptions {
    pub fn is_any_active(&self) -> bool {
        self.enabled
            && (self.bypass_requirements
                || self.bypass_msa
                || self.disable_data_collection
                || self.classic_context_menu
                || !self.local_username.trim().is_empty())
    }
}

fn xml_escape(input: &str) -> String {
    input
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
        .replace('\'', "&apos;")
}

pub fn build_autounattend_xml(opts: &WindowsExperienceOptions) -> String {
    let mut body = String::new();

    if opts.bypass_requirements {
        body.push_str(
            r#"  <settings pass="windowsPE">
    <component name="Microsoft-Windows-Setup" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
      <RunSynchronous>
        <RunSynchronousCommand wcm:action="add">
          <Order>1</Order>
          <Description>Bypass TPM Check</Description>
          <Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f</Path>
        </RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add">
          <Order>2</Order>
          <Description>Bypass SecureBoot Check</Description>
          <Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f</Path>
        </RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add">
          <Order>3</Order>
          <Description>Bypass RAM Check</Description>
          <Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f</Path>
        </RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add">
          <Order>4</Order>
          <Description>Bypass CPU Check</Description>
          <Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassCPUCheck /t REG_DWORD /d 1 /f</Path>
        </RunSynchronousCommand>
      </RunSynchronous>
    </component>
  </settings>
"#,
        );
    }

    if opts.bypass_msa {
        body.push_str(
            r#"  <settings pass="specialize">
    <component name="Microsoft-Windows-Deployment" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
      <RunSynchronous>
        <RunSynchronousCommand wcm:action="add">
          <Order>1</Order>
          <Description>Bypass Microsoft Account</Description>
          <Path>reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\OOBE /v BypassNRO /t REG_DWORD /d 1 /f</Path>
        </RunSynchronousCommand>
      </RunSynchronous>
    </component>
  </settings>
"#,
        );
    }

    let mut oobe = String::new();
    if opts.disable_data_collection {
        oobe.push_str(
            r#"      <OOBE>
        <ProtectYourPC>3</ProtectYourPC>
        <HideEULAPage>true</HideEULAPage>
        <HideOnlineAccountScreens>true</HideOnlineAccountScreens>
      </OOBE>
"#,
        );
    }

    let safe_user: String = opts
        .local_username
        .trim()
        .chars()
        .filter(|c| !r#"\/"[]:|<>+=;,?*@"#.contains(*c))
        .take(20)
        .collect();
    if !safe_user.is_empty() {
        oobe.push_str(&format!(
            r#"      <UserAccounts>
        <LocalAccounts>
          <LocalAccount wcm:action="add">
            <Name>{}</Name>
            <Group>Administrators</Group>
            <Password>
              <Value></Value>
              <PlainText>true</PlainText>
            </Password>
          </LocalAccount>
        </LocalAccounts>
      </UserAccounts>
"#,
            xml_escape(&safe_user)
        ));
    }

    if opts.classic_context_menu {
        oobe.push_str(
            r#"      <FirstLogonCommands>
        <SynchronousCommand wcm:action="add">
          <Order>1</Order>
          <Description>Restore Classic Context Menu</Description>
          <CommandLine>reg add &quot;HKCU\Software\Classes\CLSID\{86ca1aa0-34aa-4e8b-a509-50c905bae2a2}\InprocServer32&quot; /ve /d &quot;&quot; /f</CommandLine>
        </SynchronousCommand>
      </FirstLogonCommands>
"#,
        );
    }

    if !oobe.is_empty() {
        body.push_str(&format!(
            r#"  <settings pass="oobeSystem">
    <component name="Microsoft-Windows-Shell-Setup" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
{oobe}    </component>
  </settings>
"#
        ));
    }

    format!(
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<unattend xmlns=\"urn:schemas-microsoft-com:unattend\" xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\">\n{body}</unattend>\n"
    )
}
