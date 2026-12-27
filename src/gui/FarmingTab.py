from pathlib import Path

import cv2
import numpy as np
from PySide6.QtCore import QSize, QTimer, Qt
from PySide6.QtGui import QIcon, QImage, QPixmap
from PySide6.QtWidgets import (
    QButtonGroup, QHBoxLayout, QLabel, QLineEdit, QListWidget, QListWidgetItem, QSpinBox,
)

from ok import Icon, og
from ok.ui.qt.kit.buttons import Button
from ok.ui.qt.kit.inputs import ComboBox
from ok.ui.qt.widget.CustomTab import CustomTab
from ok.ui.qt.widget.UpdateConfigWidgetItem import value_to_string
from src.overworld.farming.catalog import WorldCatalog


class FarmingTab(CustomTab):
    """Page for choosing a material, mob, plant/ore, or chest to farm and launching FarmWorldTask."""

    def __init__(self, catalog=None, pictures_folder="assets/farming/pictures"):
        super().__init__()
        self.catalog = catalog if catalog is not None else WorldCatalog.load()
        self.pictures_folder = Path(pictures_folder)
        self._icons = {}
        self.kind = "mob"

        header = QHBoxLayout()
        title = QLabel(self.tr("Farming"))
        title.setProperty("role", "subtitle")
        header.addWidget(title)
        header.addStretch(1)
        self.start_button = Button(self.tr("Start"), icon="play", variant="primary")
        self.stop_button = Button(self.tr("Stop"), icon="x")
        self.start_button.clicked.connect(self.start_clicked)
        self.stop_button.clicked.connect(self.stop_clicked)
        header.addWidget(self.start_button)
        header.addWidget(self.stop_button)
        self.addLayout(header)

        filters = QHBoxLayout()
        self.kind_group = QButtonGroup(self)
        self.kind_group.setExclusive(True)
        self.kind_buttons = {}
        for kind, label in (
            ("material", self.tr("Materials")),
            ("mob", self.tr("Mobs")),
            ("gather", self.tr("Plants & ores")),
            ("chest", self.tr("Chests")),
        ):
            button = Button(label)
            button.setCheckable(True)
            button.setChecked(kind == self.kind)
            button.clicked.connect(lambda _=False, k=kind: self.set_kind(k))
            self.kind_group.addButton(button)
            self.kind_buttons[kind] = button
            filters.addWidget(button)

        self.map_combo = ComboBox()
        used_maps = {map_id for entry in self.catalog.entries for map_id in entry.places}
        for map_id, map_name in self.catalog.maps.items():
            if map_id in used_maps:
                self.map_combo.addItem(map_name, userData=map_id)
        self.map_combo.currentIndexChanged.connect(lambda *_: self.refresh_list())
        self.map_combo.setMaximumWidth(320)
        filters.addWidget(self.map_combo)

        self.search_edit = QLineEdit()
        self.search_edit.setPlaceholderText(self.tr("Search by name (English or Chinese)"))
        self.search_edit.setClearButtonEnabled(True)
        self.search_edit.textChanged.connect(lambda *_: self.refresh_list())
        filters.addWidget(self.search_edit, 1)
        self.addLayout(filters)

        self.list_widget = QListWidget()
        self.list_widget.setIconSize(QSize(48, 48))
        self.list_widget.setUniformItemSizes(True)
        self.list_widget.currentItemChanged.connect(lambda *_: self.refresh_status())
        self.vBoxLayout.addWidget(self.list_widget, 1)

        footer = QHBoxLayout()
        footer.addWidget(QLabel(self.tr("Places to farm")))
        self.places_spin = QSpinBox()
        self.places_spin.setRange(1, 100)
        self.places_spin.setValue(5)
        footer.addWidget(self.places_spin)
        footer.addSpacing(12)
        self.status_label = QLabel("")
        self.status_label.setProperty("role", "secondary")
        footer.addWidget(self.status_label, 1)
        self.addLayout(footer)

        self.timer = QTimer(self)
        self.timer.setInterval(500)
        self.timer.timeout.connect(self.refresh_status)
        self.refresh_list()

    @property
    def name(self):
        return self.tr("Farming")

    @property
    def icon(self):
        return Icon.GAME

    def showEvent(self, event):
        super().showEvent(event)
        self.refresh_status()
        self.timer.start()

    def hideEvent(self, event):
        self.timer.stop()
        super().hideEvent(event)

    def set_kind(self, kind):
        if kind == self.kind:
            return
        self.kind = kind
        self.kind_buttons[kind].setChecked(True)
        self.refresh_list()

    def current_map_id(self):
        index = self.map_combo.currentIndex()
        return self.map_combo.itemData(index) if index >= 0 else None

    def selected_entry(self):
        item = self.list_widget.currentItem()
        return item.data(Qt.UserRole) if item is not None else None

    def refresh_list(self):
        previous = self.selected_entry()
        previous_key = (previous.kind, previous.title) if previous is not None else None
        map_id = self.current_map_id()
        self.list_widget.blockSignals(True)
        try:
            self.list_widget.clear()
            if map_id is not None:
                entries = sorted(
                    self.catalog.on(map_id, self.search_edit.text(), self.kind),
                    key=lambda entry: (-len(entry.places[map_id]), entry.title),
                )
                for entry in entries:
                    count = len(entry.places[map_id])
                    if entry.english and entry.chinese and entry.chinese != entry.english:
                        label = f"{entry.title}  {entry.chinese}  ({count})"
                    else:
                        label = f"{entry.title}  ({count})"
                    mobs = ", ".join(mob.title for mob in entry.mobs if map_id in mob.places)
                    if mobs:
                        label += f"  ·  {mobs}"
                    item = QListWidgetItem(self._load_icon(entry.picture), label)
                    item.setToolTip(mobs)
                    item.setData(Qt.UserRole, entry)
                    self.list_widget.addItem(item)
                    if (entry.kind, entry.title) == previous_key:
                        self.list_widget.setCurrentItem(item)
        finally:
            self.list_widget.blockSignals(False)
        self.refresh_status()

    def _load_icon(self, filename):
        if filename in self._icons:
            return self._icons[filename]
        icon = QIcon()
        if filename:
            path = self.pictures_folder / filename
            if path.is_file():
                pixmap = QPixmap(str(path))
                if pixmap.isNull():
                    # ok-pyside-minimal may omit the webp plugin; decode via cv2.
                    try:
                        image = cv2.imdecode(np.fromfile(str(path), dtype=np.uint8), cv2.IMREAD_UNCHANGED)
                    except (OSError, cv2.error):
                        image = None
                    if image is not None:
                        if image.ndim == 3 and image.shape[2] == 4:
                            data = cv2.cvtColor(image, cv2.COLOR_BGRA2RGBA)
                            fmt = QImage.Format_RGBA8888
                        elif image.ndim == 3:
                            data = cv2.cvtColor(image, cv2.COLOR_BGR2RGB)
                            fmt = QImage.Format_RGB888
                        else:
                            data = image
                            fmt = QImage.Format_Grayscale8
                        data = np.ascontiguousarray(data)
                        h, w = data.shape[:2]
                        pixmap = QPixmap.fromImage(QImage(data.data, w, h, data.strides[0], fmt).copy())
                if not pixmap.isNull():
                    icon = QIcon(pixmap)
        self._icons[filename] = icon
        return icon

    def _task(self):
        if self.executor is None:
            return None
        from src.task.FarmWorldTask import FarmWorldTask
        return self.executor.get_task_by_class(FarmWorldTask)

    def start_clicked(self):
        task = self._task()
        entry = self.selected_entry()
        map_id = self.current_map_id()
        if task is None or task.enabled or entry is None or map_id is None:
            return
        task.config["Target"] = entry.title
        task.config["Kind"] = entry.kind
        task.config["Map"] = map_id
        task.config["Places to Visit"] = self.places_spin.value()
        og.app.start_controller.start(task)
        self.refresh_status()

    def stop_clicked(self):
        task = self._task()
        if task and task.enabled:
            task.disable()
            task.unpause()

    def refresh_status(self):
        task = self._task()
        running = bool(task and task.enabled)
        chosen = self.selected_entry() is not None
        self.start_button.setEnabled(task is not None and chosen and not running)
        self.stop_button.setEnabled(running)
        info = dict(task.info) if task and task.info else {}
        parts = []
        for key, value in info.items():
            text = value_to_string(value)
            if text:
                parts.append(f"{self.tr(str(key))}: {text}")
        self.status_label.setText(" · ".join(parts))
