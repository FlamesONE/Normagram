#pragma once

void ScaleSetting(SectionBuilder &b, const char *key, int low, int high, int standard) {
	const auto c = b.controller();
	Action(b, key, [=] {
		c->show(Box([=](BoxPtr box) {
			box->setTitle(Phrase(key));
			const auto widget = box->addRow(object_ptr<Ui::RpWidget>(box), st::boxRowPadding);
			widget->resize(1, style::ConvertScale(95));
			auto controls = ::Settings::MakeSliderWithLabel(box,
				st::settingsScale, st::settingsScaleLabel, st::normalFont->spacew * 2, style::ConvertScale(44), true);
			const auto slider = controls.slider;
			const auto label = controls.label;
			box->addRow(std::move(controls.widget), st::boxRowPadding);
			const auto value = box->lifetime().make_state<int>(Option(key).toInt(standard));
			const auto update = [=](double ratio) {
				*value = low + int(std::round((high - low) * ratio));
				label->setText(QString::number(*value));
				widget->update();
			};
			widget->paintRequest() | rpl::on_next([=] {
				auto p = QPainter(widget);
				p.setRenderHint(QPainter::Antialiasing);
				p.fillRect(widget->rect(), st::windowBgOver);
				const auto option = std::string_view(key);
				const auto w = widget->width();
				auto rect = widget->rect().adjusted(12, 8, -12, -8);
				if (option == "bubble_width") rect.setWidth(rect.width() * *value / high);
				const auto radius = style::ConvertScale(option == "bubble_radius" ? *value : Option("bubble_radius").toInt());
				p.setPen(Qt::NoPen);
				if (option == "deleted_opacity" && !LessTransparency()) p.setOpacity(*value / 100.);
				p.setBrush(st::windowBg);
				p.drawRoundedRect(rect, radius, radius);
				p.setBrush(st::windowActiveTextFg);
				const auto r = option == "avatar_radius" ? *value : Option("avatar_radius").toInt();
				const auto size = style::ConvertScale(30);
				p.drawRoundedRect(QRect(20, (widget->height() - size) / 2, size, size), r * size / 100., r * size / 100.);
				p.setPen(st::windowFg->c);
				p.drawText(rect.adjusted(size + 16, 0, -4, 0), Qt::AlignVCenter, Text("ng_try"));
				p.setOpacity(1.);
				p.setPen(st::windowActiveTextFg->c);
				const auto x = 10 + (w - 20) * (standard - low) / (high - low);
				p.drawLine(x, widget->height() - 6, x, widget->height());
			}, widget->lifetime());
			slider->setValue(double(*value - low) / (high - low));
			slider->setChangeProgressCallback(update);
			slider->setChangeFinishedCallback(update);
			update(slider->value());
			Row(box->verticalLayout(), Text("scale_default").arg(standard), [=] {
				slider->setValue(double(standard - low) / (high - low));
				update(slider->value());
			});
			box->addButton(Phrase("save"), [=] {
				auto settings = Preferences();
				settings.options.insert(QLatin1String(key), *value);
				Update(c, settings);
				RefreshLayout();
				box->closeBox();
			});
			Cancel(box);
		}));
	}, Value([=](const Settings &) {
		const auto percent = std::string_view(key) == "avatar_radius"
			|| std::string_view(key) == "deleted_opacity";
		return QString::number(Option(key).toInt(standard)) + (percent ? u"%"_q : QString());
	}));
}

void MarkBox(Controller *c) {
	c->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("deleted_mark"));
		const auto input = box->addRow(object_ptr<Ui::InputField>(box, st::settingsDeviceName,
			Phrase("mark_hint"), Option("deleted_mark").toString()));
		input->setMaxLength(16);
		const auto preview = box->addRow(object_ptr<Ui::RpWidget>(box), st::boxRowPadding);
		preview->resize(1, style::ConvertScale(62));
		preview->paintRequest() | rpl::on_next([=] {
			auto p = QPainter(preview);
			for (auto i = 0; i != 2; ++i) {
				const auto w = preview->width() / 2;
				const auto area = QRect(i * w, 0, w, preview->height());
				p.fillRect(area, i ? QColor(34, 50, 66) : QColor(232, 245, 255));
				p.setPen(i ? Qt::white : Qt::black);
				const auto mark = input->getLastText().trimmed();
				p.drawText(area, Qt::AlignCenter, (mark.isEmpty() ? u"🗑"_q : mark) + u"  17:30"_q);
			}
		}, preview->lifetime());
		input->changes() | rpl::on_next([=] { preview->update(); }, box->lifetime());
		for (const auto value : { u""_q, u"✕"_q, u"👁"_q }) {
			Row(box->verticalLayout(), value.isEmpty() ? Text("mark_bin") : value, [=] { input->setText(value); });
		}
		box->addButton(Phrase("save"), [=] {
			auto s = Preferences();
			s.options.insert(u"deleted_mark"_q, input->getLastText().trimmed());
			s.showDeletedLabel = true;
			Update(c, s);
			RefreshLayout();
			box->closeBox();
		});
		Cancel(box);
	}));
}

void ApplyNight() {
	if (!Enabled("night_schedule")) return;
	const auto now = QTime::currentTime().hour();
	const auto start = Option("night_start").toInt();
	const auto end = Option("night_end").toInt();
	if (Core::App().settings().systemDarkModeEnabled()) return;
	const auto dark = start < end ? now >= start && now < end : now >= start || now < end;
	if (start != end && Window::Theme::IsNightMode() != dark) {
		Window::Theme::ToggleNightMode();
		Window::Theme::KeepApplied();
	}
}
