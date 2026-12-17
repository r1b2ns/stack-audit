import Foundation
import StackAuditKit

public enum StackAudit {
    public enum Secrets: Equatable {
        case mask(extraHeaders: [String] = [], extraFields: [String] = [], allow: [String] = [])
        case show
        case showAfterHandshake(extraHeaders: [String] = [], extraFields: [String] = [], allow: [String] = [])
    }

    public enum Access: Equatable {
        case open
        case handshake(publicKey: String, sessionTTL: TimeInterval = 1800, appId: String? = nil)
        case hidden
    }

    public enum Network: Equatable {
        case automatic
        case manual
    }

    public struct Configuration {
        public var secrets: Secrets = .mask()
        public var access: Access = .open
        public var network: Network = .automatic
        public var retention: TimeInterval = 7 * 24 * 3600
        public var maxBodySize: Int64 = 1024 * 1024
        public var maxStorage: Int64 = 200 * 1024 * 1024
        public var shakeToOpen: Bool = true
        public var watchStandardUserDefaults: Bool = true

        public init() {}
    }

    public enum ConfigurationError: Error, Equatable {
        case invalid(String)
    }

    public static var shakeToOpen: Bool = true

    public static func start(_ configure: (inout Configuration) -> Void = { _ in }) {
        var configuration = Configuration()
        configure(&configuration)
        do {
            try start(configuration)
        } catch let ConfigurationError.invalid(message) {
            preconditionFailure(message)
        } catch {
            preconditionFailure(error.localizedDescription)
        }
    }

    public static func start(_ configuration: Configuration) throws {
        do {
            try StackAuditBridge.shared.start(options: options(from: configuration), cipher: KeychainCipher())
        } catch {
            throw ConfigurationError.invalid(error.localizedDescription)
        }
        shakeToOpen = configuration.shakeToOpen
        ShakeToOpen.install()
        MetricKitCapture.enable()
        installCaptures(for: configuration.network)
        if configuration.watchStandardUserDefaults {
            watch(UserDefaults.standard)
        }
    }

    static func installCaptures(
        for network: Network,
        http: () -> Void = NetworkCapture.enable,
        webSocket: () -> Void = WebSocketCapture.enable
    ) {
        guard network == .automatic else { return }
        http()
        webSocket()
    }

    private static var watchers: [String: UserDefaultsWatcher] = [:]

    static let defaultsEditor: UserDefaultsEditor = {
        let editor = UserDefaultsEditor()
        StackAuditBridge.shared.registerStorageEditor(source: UserDefaultsEditor.source, editor: editor)
        StackAuditBridge.shared.registerStorageBrowser(source: UserDefaultsEditor.source, browser: editor)
        return editor
    }()

    public static func watch(_ defaults: UserDefaults, suiteName: String? = nil) {
        let name = suiteName ?? "standard"
        defaultsEditor.add(defaults, name: name, domain: suiteName ?? Bundle.main.bundleIdentifier)
        guard watchers[name] == nil else { return }
        let watcher = UserDefaultsWatcher(defaults: defaults, name: name, domain: suiteName ?? Bundle.main.bundleIdentifier)
        watcher.start()
        watchers[name] = watcher
    }

    public enum HandshakeOutcome: Equatable {
        case accepted
        case rejected(String)
    }

    @discardableResult
    public static func handshake(token: String) -> HandshakeOutcome {
        StackAuditBridge.shared.handshake(token: token).map(HandshakeOutcome.rejected) ?? .accepted
    }

    @discardableResult
    public static func handle(url: URL) -> Bool {
        StackAuditBridge.shared.handleLink(url: url.absoluteString)
    }

    public static var deviceId: String? {
        StackAuditBridge.shared.deviceId
    }

    @discardableResult
    public static func show() -> Bool {
        StackAuditBridge.shared.show()
    }

    static func options(from configuration: Configuration) -> BridgeOptions {
        let options = BridgeOptions()
        switch configuration.secrets {
        case let .mask(headers, fields, allowed):
            options.secrets = .mask
            options.extraHeaders = headers
            options.extraFields = fields
            options.allowed = allowed
        case .show:
            options.secrets = .show
        case let .showAfterHandshake(headers, fields, allowed):
            options.secrets = .showAfterHandshake
            options.extraHeaders = headers
            options.extraFields = fields
            options.allowed = allowed
        }
        switch configuration.access {
        case .open:
            options.access = .open
        case let .handshake(publicKey, ttl, appId):
            options.access = .handshake
            options.publicKey = publicKey
            options.sessionTtlSeconds = Int64(ttl)
            options.appId = appId
        case .hidden:
            options.access = .hidden
        }
        options.retentionSeconds = Int64(configuration.retention)
        options.maxBodySize = configuration.maxBodySize
        options.maxStorage = configuration.maxStorage
        return options
    }
}

public extension URLSessionConfiguration {
    @discardableResult
    func audited() -> URLSessionConfiguration {
        NetworkCapture.insert(into: self)
        return self
    }
}
