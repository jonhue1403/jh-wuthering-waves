"""Visual branding overrides for the JH WuWa fork."""

from __future__ import annotations

import ctypes

DEFAULT_ACCENT = "#14B8A6"
DEFAULT_BADGE = "PERSONAL BUILD"
DEFAULT_APP_ID = "com.jh.wuwa.desktop"


def _set_windows_app_id(app_id: str) -> None:
    try:
        ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(app_id)
    except (AttributeError, OSError):
        pass


def _branding_qss(accent_hex: str, is_dark: bool) -> str:
    if is_dark:
        badge_bg = "rgba(20, 184, 166, 0.20)"
        badge_fg = "#5EEAD4"
        badge_border = "rgba(94, 234, 212, 0.55)"
        stripe = accent_hex
    else:
        badge_bg = "rgba(13, 148, 136, 0.14)"
        badge_fg = "#0F766E"
        badge_border = "rgba(13, 148, 136, 0.45)"
        stripe = "#0D9488"
    return (
        f"\nQWidget#kitTitleBar {{ border-top: 2px solid {stripe}; }}"
        f"\nQLabel#titleBadge {{"
        f" background: {badge_bg};"
        f" color: {badge_fg};"
        f" border: 1px solid {badge_border};"
        f" border-radius: 6px;"
        f" padding: 1px 8px;"
        f" font-weight: 600;"
        f" }}"
    )


def apply_branding(config: dict) -> None:
    """Apply JH WuWa taskbar identity, accent color, titlebar stripe, and badge."""
    app_id = config.get("windows_app_id") or DEFAULT_APP_ID
    _set_windows_app_id(app_id)

    if (config.get("gui") or {}).get("type", "qt") != "qt":
        return

    accent_hex = config.get("gui_accent_color") or DEFAULT_ACCENT
    badge_prefix = config.get("gui_badge") or DEFAULT_BADGE

    try:
        from PySide6.QtGui import QColor
        from ok.ui.qt.MainWindow import MainWindow
        from ok.ui.qt.kit.theme import ThemeManager, theme as kit_theme
        from ok.ui.qt.kit.window import TitleBar
    except Exception:
        return

    kit_theme.set_accent(QColor(accent_hex))

    if not getattr(MainWindow, "_jh_wuwa_branded", False):
        def _custom_accent(self, color_type_name="Accent"):
            return QColor(accent_hex)

        MainWindow._system_accent = _custom_accent
        MainWindow._jh_wuwa_branded = True

    if not getattr(ThemeManager, "_jh_wuwa_branded", False):
        orig_stylesheet = ThemeManager.stylesheet

        def _branded_stylesheet(self):
            return orig_stylesheet(self) + _branding_qss(accent_hex, self.is_dark())

        ThemeManager.stylesheet = _branded_stylesheet
        ThemeManager._jh_wuwa_branded = True

    if not getattr(TitleBar, "_jh_wuwa_branded", False):
        orig_set_badge = TitleBar.set_badge

        def _branded_set_badge(self, text: str) -> None:
            parts = [badge_prefix]
            if text:
                parts.append(text)
            orig_set_badge(self, " · ".join(parts))

        TitleBar.set_badge = _branded_set_badge
        TitleBar._jh_wuwa_branded = True
