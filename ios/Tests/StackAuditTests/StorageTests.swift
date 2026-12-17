import Foundation
import SQLite3
import StackAuditKit
import XCTest
@testable import StackAudit

final class StorageTests: XCTestCase {
    override func setUp() async throws {
        TestSupport.startOnce()
        try await StackAuditKit.StackAudit.shared.clear()
    }

    private func log() async throws -> String {
        try await StackAuditKit.StackAudit.shared.flush()
        return try await StackAuditKit.StackAudit.shared.exportJsonl(includeSecrets: true)
    }

    func testUserDefaultsChangesAreDiffed() async throws {
        let suite = "io.github.r1b2ns.stackaudit.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defaults.set("light", forKey: "theme")
        let watcher = UserDefaultsWatcher(defaults: defaults, name: "test-suite", domain: suite)
        watcher.start()
        defaults.set("dark", forKey: "theme")
        defaults.set("abcdefghijkl9999", forKey: "access_token")
        defaults.set(true, forKey: "com.apple.something")
        defaults.removeObject(forKey: "theme")
        watcher.check()
        watcher.stop()
        defaults.removePersistentDomain(forName: suite)

        let text = try await log()
        XCTAssertTrue(text.contains("test-suite set theme"), text)
        XCTAssertTrue(text.contains("test-suite remove theme"), text)
        XCTAssertTrue(text.contains("••••9999"), text)
        XCTAssertFalse(text.contains("abcdefghijkl9999"))
        XCTAssertFalse(text.contains("com.apple.something"))
    }

    func testUserDefaultsEditorKeepsTheStoredType() throws {
        let suite = "io.github.r1b2ns.stackaudit.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("light", forKey: "theme")
        defaults.set(true, forKey: "onboarded")
        defaults.set(3, forKey: "launches")
        defaults.set(1.5, forKey: "ratio")
        defaults.set(Data([1, 2]), forKey: "blob")
        let editor = UserDefaultsEditor()
        editor.add(defaults, name: "test-suite")

        XCTAssertTrue(editor.write(store: "test-suite", key: "theme", value: "dark"))
        XCTAssertEqual(defaults.string(forKey: "theme"), "dark")

        XCTAssertTrue(editor.write(store: "test-suite", key: "onboarded", value: "false"))
        XCTAssertEqual(defaults.object(forKey: "onboarded") as? Bool, false)
        XCTAssertFalse(editor.write(store: "test-suite", key: "onboarded", value: "maybe"))

        XCTAssertTrue(editor.write(store: "test-suite", key: "launches", value: "10"))
        XCTAssertEqual(defaults.integer(forKey: "launches"), 10)
        XCTAssertFalse(editor.write(store: "test-suite", key: "launches", value: "ten"))

        XCTAssertTrue(editor.write(store: "test-suite", key: "ratio", value: "2.25"))
        XCTAssertEqual(defaults.double(forKey: "ratio"), 2.25)

        XCTAssertTrue(editor.write(store: "test-suite", key: "new_key", value: "hello"))
        XCTAssertEqual(defaults.string(forKey: "new_key"), "hello")

        XCTAssertFalse(editor.canEdit(store: "test-suite", key: "blob"))
        XCTAssertFalse(editor.write(store: "test-suite", key: "blob", value: "x"))
        XCTAssertFalse(editor.canEdit(store: "unknown", key: "theme"))
    }

    func testUserDefaultsEditorListsTheSuiteWithTypes() throws {
        let suite = "io.github.r1b2ns.stackaudit.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("dark", forKey: "theme")
        defaults.set(true, forKey: "onboarded")
        defaults.set(3, forKey: "launches")
        defaults.set(1.5, forKey: "ratio")
        defaults.set(Data([1, 2]), forKey: "blob")
        defaults.set(["a"], forKey: "list")
        defaults.set(true, forKey: "com.apple.hidden")
        let editor = UserDefaultsEditor()
        editor.add(defaults, name: "list-suite", domain: suite)

        XCTAssertEqual(editor.stores(), ["list-suite"])
        let entries = editor.entries(store: "list-suite")
        XCTAssertEqual(entries.map(\.key), ["blob", "launches", "list", "onboarded", "ratio", "theme"])
        let types = Dictionary(uniqueKeysWithValues: entries.map { ($0.key, $0.valueType ?? "") })
        XCTAssertEqual(types, ["blob": "Data", "launches": "Int", "list": "Array", "onboarded": "Bool", "ratio": "Double", "theme": "String"])
        XCTAssertEqual(entries.first { $0.key == "theme" }?.value, "dark")
        XCTAssertEqual(entries.first { $0.key == "blob" }?.value, "<2 bytes>")
        XCTAssertTrue(editor.entries(store: "unknown").isEmpty)
    }

    func testEditedValueIsRecordedByTheWatcher() async throws {
        let suite = "io.github.r1b2ns.stackaudit.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("light", forKey: "theme")
        let watcher = UserDefaultsWatcher(defaults: defaults, name: "edit-suite", domain: suite)
        watcher.start()
        let editor = UserDefaultsEditor()
        editor.add(defaults, name: "edit-suite")
        XCTAssertTrue(editor.write(store: "edit-suite", key: "theme", value: "dark"))
        watcher.check()
        watcher.stop()

        let text = try await log()
        XCTAssertTrue(text.contains("edit-suite set theme"), text)
        XCTAssertTrue(text.contains(#""newValue":"dark""#), text)
    }

    func testDescribeFormatsValues() {
        XCTAssertEqual(UserDefaultsWatcher.describe(Data([1, 2, 3])), "<3 bytes>")
        XCTAssertEqual(UserDefaultsWatcher.describe(42), "42")
    }

    func testManualSqlRecordMasksSecretColumns() async throws {
        StackAuditSQL.record(database: "app.sqlite", sql: "UPDATE user SET password = ? WHERE id = ?", arguments: ["hunter2", 7], durationMs: 2, rowsAffected: 1)
        let text = try await log()
        XCTAssertTrue(text.contains("app.sqlite: UPDATE user SET password = ? WHERE id = ?"), text)
        XCTAssertTrue(text.contains(#""arguments":["••••","7"]"#), text)
    }

    func testSqliteTraceRecordsStatements() async throws {
        var db: OpaquePointer?
        XCTAssertEqual(sqlite3_open(":memory:", &db), SQLITE_OK)
        XCTAssertTrue(StackAuditSQL.trace(db!, name: "memory.db"))
        XCTAssertEqual(sqlite3_exec(db, "CREATE TABLE t(a INTEGER); INSERT INTO t VALUES (1);", nil, nil, nil), SQLITE_OK)
        sqlite3_close(db)
        let text = try await log()
        XCTAssertTrue(text.contains("memory.db: CREATE TABLE t(a INTEGER)"), text)
        XCTAssertTrue(text.contains("memory.db: INSERT INTO t VALUES (1)"), text)
    }

    func testSqliteTraceMasksSecretLiterals() async throws {
        var db: OpaquePointer?
        XCTAssertEqual(sqlite3_open(":memory:", &db), SQLITE_OK)
        XCTAssertTrue(StackAuditSQL.trace(db!, name: "secrets.db"))
        let sql = "CREATE TABLE session(id INTEGER, token TEXT); INSERT INTO session (id, token) VALUES (1, 'abcdefgh12345678'); UPDATE session SET token = 'zzzz-secret' WHERE id = 1;"
        XCTAssertEqual(sqlite3_exec(db, sql, nil, nil, nil), SQLITE_OK)
        sqlite3_close(db)
        let text = try await log()
        XCTAssertTrue(text.contains("INSERT INTO session (id, token) VALUES (1, '••••5678')"), text)
        XCTAssertTrue(text.contains("UPDATE session SET token = '••••' WHERE id = 1"), text)
        XCTAssertFalse(text.contains("abcdefgh12345678"))
        XCTAssertFalse(text.contains("zzzz-secret"))
    }
}
