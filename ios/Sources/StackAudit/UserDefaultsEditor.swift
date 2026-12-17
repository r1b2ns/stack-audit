import Foundation
import StackAuditKit

final class UserDefaultsEditor: NSObject, StorageEditor {
    static let source = "user_defaults"

    private let lock = NSLock()
    private var stores: [String: UserDefaults] = [:]

    func add(_ defaults: UserDefaults, name: String) {
        lock.lock()
        stores[name] = defaults
        lock.unlock()
    }

    private func defaults(for store: String) -> UserDefaults? {
        lock.lock()
        defer { lock.unlock() }
        return stores[store]
    }

    func canEdit(store: String, key: String) -> Bool {
        guard let defaults = defaults(for: store) else { return false }
        return Self.isEditable(defaults.object(forKey: key))
    }

    func write(store: String, key: String, value: String) -> Bool {
        guard let defaults = defaults(for: store) else { return false }
        let current = defaults.object(forKey: key)
        guard Self.isEditable(current), let converted = Self.convert(value, like: current) else { return false }
        defaults.set(converted, forKey: key)
        return true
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
