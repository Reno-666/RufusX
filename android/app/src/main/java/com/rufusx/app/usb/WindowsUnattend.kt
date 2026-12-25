package com.rufusx.app.usb

/** Sinh autounattend.xml chuẩn Rufus 4.16 ngay trên Android khi tạo USB cài Windows. */
data class WindowsExperienceConfig(
    val enabled: Boolean = true,
    val bypassRequirements: Boolean = true,  // Bỏ qua TPM 2.0, Secure Boot, 4 GB RAM, CPU
    val bypassMsa: Boolean = true,           // Bỏ qua bắt buộc tài khoản Microsoft Online
    val disablePrivacy: Boolean = true,      // Tắt câu hỏi quyền riêng tư OOBE
    val classicContextMenu: Boolean = true   // Khôi phục menu chuột phải cổ điển Windows 11
) {
    val isAnyEnabled: Boolean
        get() = enabled && (bypassRequirements || bypassMsa || disablePrivacy || classicContextMenu)
}

object WindowsUnattendGenerator {
    fun buildXml(cfg: WindowsExperienceConfig): String {
        val peBlock = if (cfg.bypassRequirements) {
            """  <settings pass="windowsPE">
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
"""
        } else ""

        val specBlock = if (cfg.bypassMsa) {
            """  <settings pass="specialize">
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
"""
        } else ""

        val oobeParts = mutableListOf<String>()
        if (cfg.disablePrivacy) {
            oobeParts.add(
                """      <OOBE>
        <ProtectYourPC>3</ProtectYourPC>
        <HideEULAPage>true</HideEULAPage>
        <HideOnlineAccountScreens>true</HideOnlineAccountScreens>
      </OOBE>"""
            )
        }
        if (cfg.classicContextMenu) {
            oobeParts.add(
                """      <FirstLogonCommands>
        <SynchronousCommand wcm:action="add">
          <Order>1</Order>
          <Description>Restore Classic Context Menu</Description>
          <CommandLine>reg add &quot;HKCU\Software\Classes\CLSID\{86ca1aa0-34aa-4e8b-a509-50c905bae2a2}\InprocServer32&quot; /ve /d &quot;&quot; /f</CommandLine>
        </SynchronousCommand>
      </FirstLogonCommands>"""
            )
        }
        val oobeBlock = if (oobeParts.isNotEmpty()) {
            """  <settings pass="oobeSystem">
    <component name="Microsoft-Windows-Shell-Setup" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
${oobeParts.joinToString("\n")}
    </component>
  </settings>
"""
        } else ""

        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<unattend xmlns=\"urn:schemas-microsoft-com:unattend\" " +
            "xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\">\n" +
            peBlock + specBlock + oobeBlock +
            "</unattend>\n"
    }
}
