"""Sinh tệp autounattend.xml theo bộ tùy chọn Windows User Experience của Rufus 4.16."""

from __future__ import annotations

from dataclasses import dataclass
from xml.sax.saxutils import escape


@dataclass
class WindowsExperienceOptions:
    bypass_requirements: bool = True   # Bỏ qua kiểm tra TPM 2.0, Secure Boot, 4GB RAM
    bypass_msa: bool = True            # Bỏ qua bắt buộc tài khoản Microsoft Online
    disable_data_collection: bool = True
    classic_context_menu: bool = False  # Tính năng mới của Rufus 4.16
    local_username: str = ""           # Hỗ trợ tên người dùng cục bộ (kể cả dấu chấm)

    @property
    def is_any_enabled(self) -> bool:
        return (
            self.bypass_requirements
            or self.bypass_msa
            or self.disable_data_collection
            or self.classic_context_menu
            or bool(self.local_username.strip())
        )


def build_autounattend_xml(opts: WindowsExperienceOptions) -> str:
    pe_commands: list[tuple[str, str]] = []
    if opts.bypass_requirements:
        pe_commands.extend(
            [
                ("Bypass TPM Check", r"reg add HKLM\SYSTEM\Setup\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f"),
                ("Bypass SecureBoot Check", r"reg add HKLM\SYSTEM\Setup\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f"),
                ("Bypass RAM Check", r"reg add HKLM\SYSTEM\Setup\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f"),
                ("Bypass CPU Check", r"reg add HKLM\SYSTEM\Setup\LabConfig /v BypassCPUCheck /t REG_DWORD /d 1 /f"),
            ]
        )

    specialize_commands: list[tuple[str, str]] = []
    if opts.bypass_msa:
        specialize_commands.append(
            ("Bypass Microsoft Account", r"reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\OOBE /v BypassNRO /t REG_DWORD /d 1 /f")
        )

    first_logon_commands: list[tuple[str, str]] = []
    if opts.classic_context_menu:
        first_logon_commands.append(
            (
                "Restore Classic Context Menu (Rufus 4.16)",
                r'reg add "HKCU\Software\Classes\CLSID\{86ca1aa0-34aa-4e8b-a509-50c905bae2a2}\InprocServer32" /ve /d "" /f',
            )
        )

    pe_block = ""
    if pe_commands:
        items = "\n".join(
            f"""        <RunSynchronousCommand wcm:action="add">
          <Order>{i}</Order>
          <Description>{escape(desc)}</Description>
          <Path>{escape(cmd)}</Path>
        </RunSynchronousCommand>"""
            for i, (desc, cmd) in enumerate(pe_commands, 1)
        )
        pe_block = f"""  <settings pass="windowsPE">
    <component name="Microsoft-Windows-Setup" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
      <RunSynchronous>
{items}
      </RunSynchronous>
    </component>
  </settings>
"""

    spec_block = ""
    if specialize_commands:
        items = "\n".join(
            f"""        <RunSynchronousCommand wcm:action="add">
          <Order>{i}</Order>
          <Description>{escape(desc)}</Description>
          <Path>{escape(cmd)}</Path>
        </RunSynchronousCommand>"""
            for i, (desc, cmd) in enumerate(specialize_commands, 1)
        )
        spec_block = f"""  <settings pass="specialize">
    <component name="Microsoft-Windows-Deployment" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
      <RunSynchronous>
{items}
      </RunSynchronous>
    </component>
  </settings>
"""

    oobe_parts: list[str] = []
    if opts.disable_data_collection:
        oobe_parts.append(
            """      <OOBE>
        <ProtectYourPC>3</ProtectYourPC>
        <HideEULAPage>true</HideEULAPage>
        <HideOnlineAccountScreens>true</HideOnlineAccountScreens>
      </OOBE>"""
        )

    clean_user = opts.local_username.strip()
    if clean_user:
        # Chặn ký tự điều khiển hoặc ký tự cấm trong tên tài khoản Windows
        safe_user = "".join(ch for ch in clean_user if ch not in r'\/"[]:|<>+=;,?*@')[:20]
        if safe_user:
            oobe_parts.append(
                f"""      <UserAccounts>
        <LocalAccounts>
          <LocalAccount wcm:action="add">
            <Name>{escape(safe_user)}</Name>
            <Group>Administrators</Group>
            <Password>
              <Value></Value>
              <PlainText>true</PlainText>
            </Password>
          </LocalAccount>
        </LocalAccounts>
      </UserAccounts>"""
            )

    if first_logon_commands:
        fl_items = "\n".join(
            f"""        <SynchronousCommand wcm:action="add">
          <Order>{i}</Order>
          <Description>{escape(desc)}</Description>
          <CommandLine>{escape(cmd)}</CommandLine>
        </SynchronousCommand>"""
            for i, (desc, cmd) in enumerate(first_logon_commands, 1)
        )
        oobe_parts.append(f"""      <FirstLogonCommands>\n{fl_items}\n      </FirstLogonCommands>""")

    oobe_block = ""
    if oobe_parts:
        joined = "\n".join(oobe_parts)
        oobe_block = f"""  <settings pass="oobeSystem">
    <component name="Microsoft-Windows-Shell-Setup" processorArchitecture="amd64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">
{joined}
    </component>
  </settings>
"""

    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<unattend xmlns="urn:schemas-microsoft-com:unattend" '
        'xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State">\n'
        f"{pe_block}{spec_block}{oobe_block}"
        "</unattend>\n"
    )
