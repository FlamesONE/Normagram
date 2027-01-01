/*
This file is part of Telegram Desktop,
the official desktop application for the Telegram messaging service.

For license and copyright information please follow this link:
https://github.com/telegramdesktop/tdesktop/blob/master/LEGAL
*/
#include "platform/mac/specific_mac_p.h"
#include "memo/options.h"
#include "window/themes/window_theme.h"

#include "base/platform/mac/base_utilities_mac.h"
#include "base/platform/base_platform_info.h"
#include "base/timer.h"
#include "calls/calls_instance.h"
#include "core/application.h"
#include "core/core_settings.h"
#include "core/crash_reports.h"
#include "core/sandbox.h"
#include "core/version.h"
#include "mainwidget.h"
#include "mainwindow.h"
#include "media/audio/media_audio.h"
#include "menu/menu_dock.h"
#include "platform/platform_integration.h"
#include "platform/platform_specific.h"
#include "storage/localstorage.h"
#include "window/window_controller.h"

#include "styles/style_window.h"

#include <QtGui/QWindow>
#include <QtWidgets/QApplication>
#include <QtWidgets/QMenu>
#if __has_include(<QtCore/QOperatingSystemVersion>)
#include <QtCore/QOperatingSystemVersion>
#endif // __has_include(<QtCore/QOperatingSystemVersion>)
#include <Cocoa/Cocoa.h>
#include <CoreFoundation/CFURL.h>
#include <IOKit/IOKitLib.h>
#include <IOKit/hidsystem/ev_keymap.h>

using Platform::Q2NSString;
using Platform::NS2QString;

namespace {

constexpr auto kIgnoreActivationTimeoutMs = 500;

void SetupDockMenu() {
	static const auto DockMenu = std::make_unique<QMenu>();
	QObject::connect(DockMenu.get(), &QMenu::aboutToShow, [] {
		Menu::RefreshDockMenu(DockMenu.get());
	});
	DockMenu->setAsDockMenu();
}

} // namespace

@interface qVisualize : NSObject {
}

+ (id)str:(const QString &)str;
- (id)initWithString:(const QString &)str;

+ (id)bytearr:(const QByteArray &)arr;
- (id)initWithByteArray:(const QByteArray &)arr;

- (id)debugQuickLookObject;

@end // @interface qVisualize

@implementation qVisualize {
	NSString *value;

}

+ (id)bytearr:(const QByteArray &)arr {
	return [[qVisualize alloc] initWithByteArray:arr];
}
- (id)initWithByteArray:(const QByteArray &)arr {
	if (self = [super init]) {
		value = [NSString stringWithUTF8String:arr.constData()];
	}
	return self;
}

+ (id)str:(const QString &)str {
	return [[qVisualize alloc] initWithString:str];
}
- (id)initWithString:(const QString &)str {
	if (self = [super init]) {
		value = [NSString stringWithUTF8String:str.toUtf8().constData()];
	}
	return self;
}

- (id)debugQuickLookObject {
	return value;
}

@end // @implementation qVisualize

@interface ApplicationDelegate : NSObject<NSApplicationDelegate> {
}

- (BOOL) applicationShouldHandleReopen:(NSApplication *)theApplication hasVisibleWindows:(BOOL)flag;
- (void) applicationDidBecomeActive:(NSNotification *)aNotification;
- (void) applicationDidResignActive:(NSNotification *)aNotification;
- (void) receiveWakeNote:(NSNotification*)note;
- (void) receiveScreensWakeNote:(NSNotification*)note;
- (void) receiveSleepNote:(NSNotification*)note;

- (void) ignoreApplicationActivationRightNow;

@end // @interface ApplicationDelegate

ApplicationDelegate *_sharedDelegate = nil;

@implementation ApplicationDelegate {
	bool _ignoreActivation;
	base::Timer _ignoreActivationStop;
}

- (instancetype) init {
	_ignoreActivation = false;
	_ignoreActivationStop.setCallback([self] {
		_ignoreActivation = false;
	});
	return [super init];
}

- (BOOL) applicationShouldHandleReopen:(NSApplication *)theApplication hasVisibleWindows:(BOOL)flag {
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		if (Core::IsAppLaunched()) {
			if (const auto window = Core::App().activeWindow()) {
				if (window->widget()->isHidden()) {
					window->widget()->showFromTray();
				}
			}
		}
	});
	return YES;
}

- (void) applicationDidBecomeActive:(NSNotification *)aNotification {
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		if (Core::IsAppLaunched() && !_ignoreActivation) {
			Core::App().handleAppActivated();
			if (const auto window = Core::App().activeWindow()) {
				if (window->widget()->isHidden()) {
					if (Core::App().calls().hasVisiblePanel()) {
						Core::App().calls().activateCurrentCall();
					} else {
						window->widget()->showFromTray();
					}
				}
			}
		}
	});
}

- (void) applicationDidResignActive:(NSNotification *)aNotification {
}

- (void) receiveWakeNote:(NSNotification*)aNotification {
	if (!Core::IsAppLaunched()) {
		return;
	}
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		Core::App().notifySystemSleep();
		Core::App().checkLocalTime();
		Core::App().platformIntegration().requestConnectionCheck();

		LOG(("Audio Info: "
			"-receiveWakeNote: received, scheduling detach from audio device"));
		Media::Audio::ScheduleDetachFromDeviceSafe();

#if QT_VERSION < QT_VERSION_CHECK(6, 5, 0)
		Core::App().settings().setSystemDarkMode(Platform::IsDarkMode());
#endif // Qt < 6.5.0
	});
}

- (void) receiveScreensWakeNote:(NSNotification*)aNotification {
	dispatch_async(dispatch_get_main_queue(), ^{
		if (!Core::IsAppLaunched()) {
			return;
		}
		Core::Sandbox::Instance().customEnterFromEventLoop([] {
			Core::App().platformIntegration().requestConnectionCheck();
		});
	});
}

- (void) receiveSleepNote:(NSNotification*)aNotification {
	if (!Core::IsAppLaunched()) {
		return;
	}
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		Core::App().notifySystemSleep();
	});
}

- (void) ignoreApplicationActivationRightNow {
	_ignoreActivation = true;
	_ignoreActivationStop.callOnce(kIgnoreActivationTimeoutMs);
}

@end // @implementation ApplicationDelegate

// Never NSApp's delegate: setDelegate: drops the old one's NSApp observers.
@interface ApplicationHiddenObserver : NSObject {
}

- (void) receiveHideNote:(NSNotification*)note;
- (void) receiveUnhideNote:(NSNotification*)note;

- (rpl::producer<bool>) hiddenChanges;

@end // @interface ApplicationHiddenObserver

namespace {

ApplicationHiddenObserver *_hiddenObserver = nil;

} // namespace

@implementation ApplicationHiddenObserver {
	rpl::event_stream<bool> _hiddenChanges;
}

- (void) receiveHideNote:(NSNotification*)aNotification {
	if (!Core::IsAppLaunched()) {
		return;
	}
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		_hiddenChanges.fire(true);
	});
}

- (void) receiveUnhideNote:(NSNotification*)aNotification {
	if (!Core::IsAppLaunched()) {
		return;
	}
	Core::Sandbox::Instance().customEnterFromEventLoop([&] {
		_hiddenChanges.fire(false);
	});
}

- (rpl::producer<bool>) hiddenChanges {
	return _hiddenChanges.events();
}

@end // @implementation ApplicationHiddenObserver

namespace Platform {

void SetApplicationIcon(const QIcon &icon) {
	NSImage *image = nil;
	if (!icon.isNull()) {
		auto pixmap = icon.pixmap(1024, 1024);
		pixmap.setDevicePixelRatio(style::DevicePixelRatio());
		image = Q2NSImage(pixmap.toImage());
	}
	if (!image && Memo::Enabled("original_look")) {
		// Use the system rendition of Telegram when installed, including its
		// high-resolution assets. The bundled fallback is the upstream Dock PNG.
		const auto workspace = [NSWorkspace sharedWorkspace];
		if (!Window::Theme::IsNightMode()) {
			for (NSString *identifier in @[@"ru.keepcoder.Telegram", @"org.telegram.desktop"]) {
				NSURL *url = [workspace URLForApplicationWithBundleIdentifier:identifier];
				if (url) {
					image = [workspace iconForFile:url.path];
					break;
				}
			}
		}
		if (!image) {
			static const auto original = QImage(u":/gui/art/telegram_dock.png"_q);
			if (Window::Theme::IsNightMode()) {
				static const auto night = [] {
					auto result = original.convertToFormat(QImage::Format_ARGB32);
					for (auto y = 0; y < result.height(); ++y) {
						auto line = reinterpret_cast<QRgb*>(result.scanLine(y));
						for (auto x = 0; x < result.width(); ++x) {
							const auto pixel = line[x];
							const auto plane = std::clamp((qRed(pixel) - 38) / 217., 0., 1.);
							const auto shade = 1. - double(y) / result.height();
							const auto mix = [&](int c) { return qRound(c + (255 - c) * plane); };
							line[x] = qRgba(mix(19 + 17 * shade), mix(29 + 23 * shade),
								mix(44 + 27 * shade), qAlpha(pixel));
						}
					}
					return result;
				}();
				image = Q2NSImage(night);
			} else {
				image = Q2NSImage(original);
			}
		}
	}
	[[NSApplication sharedApplication] setApplicationIconImage:image];
}

rpl::producer<bool> ApplicationHiddenValue() {
	if (!_hiddenObserver) {
		return rpl::single(false);
	}
	return rpl::single(
		bool([NSApp isHidden])
	) | rpl::then(
		[_hiddenObserver hiddenChanges]
	) | rpl::distinct_until_changed();
}

} // namespace Platform

namespace Memo {

void RenameBundle() {
	const auto info = [[NSBundle mainBundle] infoDictionary];
	if ([info isKindOfClass:[NSMutableDictionary class]]) {
		((NSMutableDictionary*)info)[@"CFBundleName"] = Q2NSString(AppTitle());
	}
}

// There is no public way to change the running app's name in the Dock.
void ApplyLook() {
	Core::App().refreshApplicationIcon();
	const auto services = CFBundleGetBundleWithIdentifier(CFSTR("com.apple.LaunchServices"));
	if (!services) return;
	using Current = CFTypeRef(*)();
	using Assign = OSStatus(*)(int, CFTypeRef, CFStringRef, CFStringRef, CFDictionaryRef*);
	const auto current = reinterpret_cast<Current>(
		CFBundleGetFunctionPointerForName(services, CFSTR("_LSGetCurrentApplicationASN")));
	const auto assign = reinterpret_cast<Assign>(
		CFBundleGetFunctionPointerForName(services, CFSTR("_LSSetApplicationInformationItem")));
	const auto key = static_cast<const CFStringRef*>(
		CFBundleGetDataPointerForName(services, CFSTR("_kLSDisplayNameKey")));
	const auto app = current ? current() : nullptr;
	if (!app || !assign || !key) return;
	constexpr auto kDefaultSession = -2;
	assign(kDefaultSession, app, *key, (__bridge CFStringRef)Q2NSString(AppTitle()), nullptr);
}

} // namespace Memo

void objc_debugShowAlert(const QString &str) {
	@autoreleasepool {

	NSAlert *alert = [[NSAlert alloc] init];
	alert.messageText = @"Debug Message";
	alert.informativeText = Q2NSString(str);
	[alert runModal];

	}
}

void objc_outputDebugString(const QString &str) {
	@autoreleasepool {

	NSLog(@"%@", Q2NSString(str));

	}
}

void objc_start() {
	// Patch: Fix macOS regression. On 10.14.4, it crashes on GPU switches.
	// See https://bugreports.qt.io/browse/QTCREATORBUG-22215
	const auto version = QOperatingSystemVersion::current();
	if (version.majorVersion() == 10
		&& version.minorVersion() == 14
		&& version.microVersion() == 4) {
		qputenv("QT_MAC_PRO_WEBENGINE_WORKAROUND", "1");
	}

	_sharedDelegate = [[ApplicationDelegate alloc] init];
	[[NSApplication sharedApplication] setDelegate:_sharedDelegate];
	[[[NSWorkspace sharedWorkspace] notificationCenter]
		addObserver: _sharedDelegate
		selector: @selector(receiveWakeNote:)
		name: NSWorkspaceDidWakeNotification object: NULL];
	[[[NSWorkspace sharedWorkspace] notificationCenter]
		addObserver: _sharedDelegate
		selector: @selector(receiveScreensWakeNote:)
		name: NSWorkspaceScreensDidWakeNotification object: NULL];
	[[[NSWorkspace sharedWorkspace] notificationCenter]
		addObserver: _sharedDelegate
		selector: @selector(receiveSleepNote:)
		name: NSWorkspaceWillSleepNotification object: NULL];
	_hiddenObserver = [[ApplicationHiddenObserver alloc] init];
	[[NSNotificationCenter defaultCenter]
		addObserver: _hiddenObserver
		selector: @selector(receiveHideNote:)
		name: NSApplicationDidHideNotification object: NSApp];
	[[NSNotificationCenter defaultCenter]
		addObserver: _hiddenObserver
		selector: @selector(receiveUnhideNote:)
		name: NSApplicationDidUnhideNotification object: NSApp];

	crl::on_main([=] { SetupDockMenu(); });
}

void objc_ignoreApplicationActivationRightNow() {
	if (_sharedDelegate) {
		[_sharedDelegate ignoreApplicationActivationRightNow];
	}
}

namespace {
	NSURL *_downloadPathUrl = nil;
}

void objc_finish() {
	if (_hiddenObserver) {
		[[NSNotificationCenter defaultCenter]
			removeObserver: _hiddenObserver
			name: NSApplicationDidHideNotification object: NSApp];
		[[NSNotificationCenter defaultCenter]
			removeObserver: _hiddenObserver
			name: NSApplicationDidUnhideNotification object: NSApp];
		[_hiddenObserver release];
		_hiddenObserver = nil;
	}
	[_sharedDelegate release];
	_sharedDelegate = nil;
	if (_downloadPathUrl) {
		[_downloadPathUrl stopAccessingSecurityScopedResource];
		_downloadPathUrl = nil;
	}
}

void objc_activateProgram(WId winId) {
	[NSApp activateIgnoringOtherApps:YES];
	if (winId) {
		NSWindow *w = [reinterpret_cast<NSView*>(winId) window];
		[w makeKeyAndOrderFront:NSApp];
	}
}

bool objc_moveFile(const QString &from, const QString &to) {
	@autoreleasepool {

	NSString *f = Q2NSString(from), *t = Q2NSString(to);
	if ([[NSFileManager defaultManager] fileExistsAtPath:t]) {
		NSData *data = [NSData dataWithContentsOfFile:f];
		if (data) {
			if ([data writeToFile:t atomically:YES]) {
				if ([[NSFileManager defaultManager] removeItemAtPath:f error:nil]) {
					return true;
				}
			}
		}
	} else {
		if ([[NSFileManager defaultManager] moveItemAtPath:f toPath:t error:nil]) {
			return true;
		}
	}

	}
	return false;
}

double objc_appkitVersion() {
	return NSAppKitVersionNumber;
}

QString objc_documentsPath() {
	NSURL *url = [[NSFileManager defaultManager] URLForDirectory:NSDocumentDirectory inDomain:NSUserDomainMask appropriateForURL:nil create:YES error:nil];
	if (url) {
		return QString::fromUtf8([[url path] fileSystemRepresentation]) + '/';
	}
	return QString();
}

QString objc_appDataPath() {
	NSURL *url = [[NSFileManager defaultManager] URLForDirectory:NSApplicationSupportDirectory inDomain:NSUserDomainMask appropriateForURL:nil create:YES error:nil];
	if (url) {
		return QString::fromUtf8([[url path] fileSystemRepresentation]) + '/' + AppName.utf16() + '/';
	}
	return QString();
}

QByteArray objc_downloadPathBookmark(const QString &path) {
#ifndef OS_MAC_STORE
	return QByteArray();
#else // OS_MAC_STORE
	NSURL *url = [NSURL fileURLWithPath:[NSString stringWithUTF8String:path.toUtf8().constData()] isDirectory:YES];
	if (!url) return QByteArray();

	NSError *error = nil;
	NSData *data = [url bookmarkDataWithOptions:NSURLBookmarkCreationWithSecurityScope includingResourceValuesForKeys:nil relativeToURL:nil error:&error];
	return data ? QByteArray::fromNSData(data) : QByteArray();
#endif // OS_MAC_STORE
}

void objc_downloadPathEnableAccess(const QByteArray &bookmark) {
#ifdef OS_MAC_STORE
	if (bookmark.isEmpty()) return;

	BOOL isStale = NO;
	NSError *error = nil;
	NSURL *url = [NSURL URLByResolvingBookmarkData:bookmark.toNSData() options:NSURLBookmarkResolutionWithSecurityScope relativeToURL:nil bookmarkDataIsStale:&isStale error:&error];
	if (!url) return;

	if ([url startAccessingSecurityScopedResource]) {
		if (_downloadPathUrl) {
			[_downloadPathUrl stopAccessingSecurityScopedResource];
		}
		_downloadPathUrl = [url retain];

		Core::App().settings().setDownloadPath(NS2QString([_downloadPathUrl path]) + '/');
		if (isStale) {
			NSData *data = [_downloadPathUrl bookmarkDataWithOptions:NSURLBookmarkCreationWithSecurityScope includingResourceValuesForKeys:nil relativeToURL:nil error:&error];
			if (data) {
				Core::App().settings().setDownloadPathBookmark(QByteArray::fromNSData(data));
				Local::writeSettings();
			}
		}
	}
#endif // OS_MAC_STORE
}

#include "memo/runtime_mac.h"
