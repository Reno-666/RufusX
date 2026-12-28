fn main() {
    #[cfg(windows)]
    {
        let mut res = winres::WindowsResource::new();
        res.set_icon("../assets/icons/rufusx.ico");
        res.set_manifest_file("rufusx.manifest");
        res.set("ProductName", "RufusX");
        res.set("FileDescription", "RufusX — Tạo USB Khởi Động & Cứu Hộ PC");
        res.set("LegalCopyright", "RufusX Project (GPL-3.0)");
        res.set("OriginalFilename", "RufusX-windows-x64.exe");
        res.compile().expect("Không thể biên dịch tài nguyên icon/manifest Windows");
    }
}
