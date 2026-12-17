import Foundation
import StackAuditKit

final class UserDefaultsEditor: NSObject, StorageEditor, StorageBrowser {
    static let source = "user_defaults"

    private struct Store {
        let defaults: UserDefaults
        let domain: String?
        let ignoredPrefixes: [String]
    }

    private let lock = NSLock()
    private var registered: [String: Store] = [:]

    func add(
        _ defaults: UserDefaults,
        name: String,
        domain: String? = nil,
        ignoredPrefixes: [String] = UserDefaultsWatcher.systemPrefixes
    ) {
        lock.lock()
        registered[name] = Store(defaults: defaults, domain: domain, ignoredPrefixes: ignoredPrefixes)
        lock.unlock()
    }

    private func store(_ name: String) -> Store? {
        lock.lock()
        defer { lock.unlock() }
        return registered[name]
    }

    func stores() -> [String] {
        lock.lock()
        defer { lock.unlock() }
        return registered.keys.sorted()
    }

    func entries(store name: String) -> [StorageEntry] {
        guard let store = self.store(name) else { return [] }
        let values = store.domain.flatMap { store.defaults.persistentDomain(forName: $0) } ?? store.defaults.dictionaryRepresentation()
        return values
            .filter { key, _ in !store.ignoredPrefixes.contains(where: { key.hasPrefix($0) }) }
            .sorted { $0.key < $1.key }
            .map { StorageEntry(key: $0.key, value: UserDefaultsWatcher.describe($0.value), valueType: Self.typeName($0.value)) }
    }

    func canEdit(store: String, key: String) -> Bool {
        guard let defaults = self.store(store)?.defaults else { return false }
        return Self.isEditable(defaults.object(forKey: key))
    }

    func write(store: String, key: String, value: String) -> Bool {
        guard let defaults = self.store(store)?.defaults else { return false }
        let current = defaults.object(forKey: key)
        guard Self.isEditable(current), let converted = Self.convert(value, like: current) else { return false }
        defaults.set(converted, forKey: key)
        return true
    }

    static func typeName(_ value: Any) -> String {
        switch value {
        case is String: return "String"
        case is Date: return "Date"
        case is Data: return "Data"
        case let number as NSNumber:
            if CFGetTypeID(number) == CFBooleanGetTypeID() { return "Bool" }
            return CFNumberIsFloatType(number) ? "Double" : "Int"
        case is [Any]: return "Array"
        case is [String: Any]: return "Dictionary"
        default: return String(describing: type(of: value))
        }
    }

    static func isEditable(_ current: Any?) -> Bool {
        switch current {
        case nil, is String, is Date, is NSNumber: return true
        default: return false
        }
    }

    static func convert(_ text: String, like current: Any?) -> Any? {
        switch current {
        case nil, is String:
            return text
        case is Date:
            return ISO8601DateFormatter().date(from: text.trimmingCharacters(in: .whitespaces))
        case let number as NSNumber:
            let trimmed = text.trimmingCharacters(in: .whitespaces)
            if CFGetTypeID(number) == CFBooleanGetTypeID() {
                switch trimmed.lowercased() {
                case "true", "yes", "1": return true
                case "false", "no", "0": return false
                default: return nil
                }
            }
            if CFNumberIsFloatType(number) {
                return Double(trimmed)
            }
            return Int(trimmed)
        default:
            return nil
        }
    }
}
