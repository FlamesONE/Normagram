#pragma once
#include "memo/runtime_api.h"
#include <QtCore/QStandardPaths>
#include <QtCore/QSaveFile>
#include <QtCore/QDir>
#include <QtCore/QRegularExpression>
#include <QtCore/QLocale>
#include <QtCore/QPointer>
#include <QtGui/QAction>

namespace {
QPointer<QAction> updateAction;
NSString *const kNormagramAvailableBuild = @"NormagramAvailableBuild";

bool HasNewBuild() {
	NSString *installed = [NSBundle.mainBundle objectForInfoDictionaryKey:@"CFBundleVersion"];
	return [NSUserDefaults.standardUserDefaults integerForKey:kNormagramAvailableBuild] > installed.integerValue;
}

void RecordBuild(NSInteger build) {
	[NSUserDefaults.standardUserDefaults setInteger:build forKey:kNormagramAvailableBuild];
	if (updateAction) updateAction->setVisible(HasNewBuild());
}
}

@protocol NormagramUpdateItem
@property (readonly) NSString *versionString;
@end

@interface NormagramReleaseObserver : NSObject
@end

@implementation NormagramReleaseObserver
- (void)updater:(id)sender didFindValidUpdate:(id<NormagramUpdateItem>)item {
	RecordBuild(item.versionString.integerValue);
}
- (void)updaterDidNotFindUpdate:(id)sender error:(NSError *)error {
	RecordBuild(0);
}
@end

@protocol NormagramSparkle
- (instancetype)initWithUpdaterDelegate:(id)delegate userDriverDelegate:(id)driver;
- (IBAction)checkForUpdates:(id)sender;
@end

namespace Memo {
namespace {
int clientId = 0;
QByteArray clientHash;
id<NormagramSparkle> updater = nil;

void StartUpdater() {
	const auto bundle = NSBundle.mainBundle;
	if (![bundle objectForInfoDictionaryKey:@"SUPublicEDKey"]) return;
	NSString *path = [bundle.privateFrameworksPath stringByAppendingPathComponent:@"Sparkle.framework"];
	if (![[NSBundle bundleWithPath:path] load]) return;
	id controller = [NSClassFromString(@"SPUStandardUpdaterController") alloc];
	static NormagramReleaseObserver *observer = [[NormagramReleaseObserver alloc] init];
	updater = [controller initWithUpdaterDelegate:observer userDriverDelegate:nil];
}

bool ReadClient(const QByteArray &bytes) {
	const auto values = bytes.trimmed().split('\n');
	if (values.size() != 2 || values[0].toInt() <= 0
		|| !QRegularExpression(u"^[0-9a-fA-F]{32}$"_q).match(QString::fromLatin1(values[1])).hasMatch()) {
		return false;
	}
	clientId = values[0].toInt();
	clientHash = values[1];
	return true;
}
} // namespace

void BindUpdateAction(QAction *action) {
	updateAction = action;
	action->setVisible(updater && HasNewBuild());
}

void CheckForUpdates() {
	if (updater) {
		[updater checkForUpdates:nil];
	} else {
		[NSWorkspace.sharedWorkspace openURL:[NSURL URLWithString:@"https://github.com/FlamesONE/Normagram/releases/latest"]];
	}
}

int ClientId() { return clientId; }
const char *ClientHash() { return clientHash.constData(); }

bool PrepareClient() {
	StartUpdater();
	const auto path = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)
		+ u"/normagram-client"_q;
	QFile file(path);
	if (file.open(QIODevice::ReadOnly) && ReadClient(file.read(128))) return true;
	const auto ru = QLocale::system().language() == QLocale::Russian;
	NSAlert *alert = [[NSAlert alloc] init];
	alert.messageText = @"Normagram";
	alert.informativeText = ru
		? @"Введите свои API ID и API hash из API development tools. Они сохраняются локально. Не вводите пароль и код входа."
		: @"Enter your API ID and API hash from API development tools. Stored locally. Do not enter your password or login code.";
	NSView *fields = [[NSView alloc] initWithFrame:NSMakeRect(0,0,330,72)];
	NSTextField *number = [[NSTextField alloc] initWithFrame:NSMakeRect(0,40,330,28)];
	NSSecureTextField *hash = [[NSSecureTextField alloc] initWithFrame:NSMakeRect(0,4,330,28)];
	number.placeholderString = @"API ID";
	hash.placeholderString = @"API hash";
	[fields addSubview:number];
	[fields addSubview:hash];
	alert.accessoryView = fields;
	[alert addButtonWithTitle:ru ? @"Продолжить" : @"Continue"];
	[alert addButtonWithTitle:ru ? @"Выход" : @"Quit"];
	[alert addButtonWithTitle:@"my.telegram.org"];
	[alert.window setInitialFirstResponder:number];
	for (;;) {
		const auto button = [alert runModal];
		if (button == NSAlertThirdButtonReturn) {
			[NSWorkspace.sharedWorkspace openURL:[NSURL URLWithString:@"https://my.telegram.org/apps"]];
			continue;
		}
		if (button != NSAlertFirstButtonReturn) return false;
		const auto data = QByteArray(number.stringValue.UTF8String).trimmed()
			+ '\n' + QByteArray(hash.stringValue.UTF8String).trimmed();
		if (!ReadClient(data)) {
			alert.informativeText = ru ? @"Проверьте ID и хеш из 32 символов." : @"Check the ID and 32-character hash.";
			continue;
		}
		QDir().mkpath(QFileInfo(path).absolutePath());
		QSaveFile output(path);
		if (output.open(QIODevice::WriteOnly)
			&& output.setPermissions(QFile::ReadOwner | QFile::WriteOwner)
			&& output.write(data) == data.size() && output.commit()) return true;
		alert.informativeText = ru ? @"Не удалось сохранить настройки." : @"Could not save settings.";
	}
}
} // namespace Memo
