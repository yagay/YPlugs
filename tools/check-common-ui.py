import pathlib,re
paths=list(pathlib.Path("app/src/main/java").rglob("*.kt"))
activity=next(p for p in paths if p.name=="MainActivity.kt")
s=activity.read_text()
for required in ("YCommonAppTheme","YSafeScreen","YHostedScaffold","YHostedNavigationShell","YHostedSearchBar","YHostedPermissionCenter","YHostedDiagnosticCenter","YHostedActionRow","YHostedSwitchRow","YHostedValueRow","YHostedBanner","YHostedConfirmDialog","YEmbeddedPage","YAppearanceSettings","YHostLanguagePicker","YPage","YSection"):
    assert re.search(r"\b"+required+r"\s*[({]",s),required
for p in paths:
    text=p.read_text()
    assert not re.search(r"import androidx\.compose\.(material3|foundation)\.",text),p
    assert not re.search(r"\b(?:Scaffold|TopAppBar|NavigationBar|Card|AlertDialog|AndroidView|TextView|LinearLayout)\s*\(",text),p
print("YPlugs shared UI usage verified")
