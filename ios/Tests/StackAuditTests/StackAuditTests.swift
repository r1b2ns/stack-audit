import Foundation
import StackAuditKit
import CryptoKit
import XCTest
@testable import StackAudit

final class MockURLProtocol: URLProtocol {
    static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?
    static var received: [URLRequest] = []

    override class func canInit(with request: URLRequest) -> Bool { true }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.received.append(request)
        do {
            guard let handler = Self.handler else { throw URLError(.badServerResponse) }
            let (response, data) = try handler(request)
            if (300 ..< 400).contains(response.statusCode),
               let location = response.value(forHTTPHeaderField: "Location"),
               let target = URL(string: location, relativeTo: request.url) {
                var next = request
                next.url = target.absoluteURL
                client?.urlProtocol(self, wasRedirectedTo: next, redirectResponse: response)
                return
            }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

final class StackAuditTests: XCTestCase {
    override func setUp() async throws {
        TestSupport.startOnce()
        StackAuditURLProtocol.innerProtocolClasses = [MockURLProtocol.self]
        MockURLProtocol.received = []
        MockURLProtocol.handler = { request in
            let response = HTTPURLResponse(
                url: request.url!,
                statusCode: 201,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json", "Set-Cookie": "sid=1"]
            )!
            return (response, Data(#"{"ok":true,"access_token":"zzzzzzzzzzzz9999"}"#.utf8))
        }
        clearCookies()
        try await StackAuditKit.StackAudit.shared.clear()
    }

    override func tearDown() {
        clearCookies()
    }

    private func clearCookies() {
        let storage = HTTPCookieStorage.shared
        storage.cookies?.filter { $0.domain.hasSuffix("api.test") }.forEach(storage.deleteCookie)
    }

    private func storedCookie(_ name: String) -> String? {
        HTTPCookieStorage.shared.cookies(for: URL(string: "https://api.test/")!)?.first { $0.name == name }?.value
    }

    private func respond(status: Int = 200, headers: [String: String] = [:], to request: URLRequest) -> (HTTPURLResponse, Data) {
        (HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: headers)!, Data())
    }

    private func exported() async throws -> String {
        try await StackAuditKit.StackAudit.shared.flush()
        return try await StackAuditKit.StackAudit.shared.exportJsonl(includeSecrets: true)
    }

    private func har() async throws -> String {
        try await StackAuditKit.StackAudit.shared.flush()
        return try await StackAuditKit.StackAudit.shared.exportHar(includeSecrets: true)
    }

    func testDefaultConfigurationIsCapturedAutomatically() async throws {
        let session = URLSession(configuration: .default)
        var request = URLRequest(url: URL(string: "https://api.test/items?token=abcdefghijklmnop")!)
        request.setValue("Bearer abcdefghijkl1234", forHTTPHeaderField: "Authorization")
        let (data, response) = try await session.data(for: request)

        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 201)
        XCTAssertEqual(String(decoding: data, as: UTF8.self), #"{"ok":true,"access_token":"zzzzzzzzzzzz9999"}"#)
        XCTAssertEqual(MockURLProtocol.received.count, 1)

        let log = try await exported()
        XCTAssertTrue(log.contains("https://api.test/items?token=••••mnop"), log)
        XCTAssertTrue(log.contains("Bearer ••••1234"), log)
        XCTAssertFalse(log.contains("abcdefghijkl1234"))
        XCTAssertTrue(log.contains(#""source":"urlsession""#))
        XCTAssertTrue(log.contains(#""status":201"#))
    }

    func testResponseBodyIsStoredMasked() async throws {
        let session = URLSession(configuration: .ephemeral)
        _ = try await session.data(from: URL(string: "https://api.test/token")!)
        let har = try await har()
        XCTAssertTrue(har.contains("••••9999"), har)
        XCTAssertFalse(har.contains("zzzzzzzzzzzz9999"))
    }

    func testPostBodyIsCaptured() async throws {
        let session = URLSession(configuration: .default)
        var request = URLRequest(url: URL(string: "https://api.test/login")!)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(#"{"user":"ana","password":"hunter2"}"#.utf8)
        _ = try await session.data(for: request)

        let har = try await har()
        XCTAssertTrue(har.contains("ana"), har)
        XCTAssertFalse(har.contains("hunter2"))
        XCTAssertEqual(MockURLProtocol.received.count, 1)
    }

    func testManualConfigurationWithAudited() async throws {
        let manual = URLSessionConfiguration.default
        manual.protocolClasses = []
        manual.audited()
        manual.audited()
        XCTAssertEqual(manual.protocolClasses?.filter { $0 == StackAuditURLProtocol.self }.count, 1)
        _ = try await URLSession(configuration: manual).data(from: URL(string: "https://api.test/manual")!)
        let log = try await exported()
        XCTAssertTrue(log.contains("api.test/manual"), log)
    }

    func testFailuresAreRecordedAndPropagated() async throws {
        MockURLProtocol.handler = { _ in throw URLError(.notConnectedToInternet) }
        let session = URLSession(configuration: .default)
        do {
            _ = try await session.data(from: URL(string: "https://api.test/offline")!)
            XCTFail("expected failure")
        } catch {
            XCTAssertEqual((error as? URLError)?.code, .notConnectedToInternet)
        }
        let log = try await exported()
        XCTAssertTrue(log.contains("api.test/offline"), log)
        XCTAssertTrue(log.contains(#""status":null"#), log)
    }

    func testStoredCookiesAreSentAndNewOnesAreStored() async throws {
        HTTPCookieStorage.shared.setCookie(HTTPCookie(properties: [
            .domain: "api.test", .path: "/", .name: "guest", .value: "guestcookievalue", .secure: "TRUE",
        ])!)
        MockURLProtocol.handler = { [unowned self] request in
            respond(headers: ["Set-Cookie": "session=abc; Path=/; Secure; HttpOnly"], to: request)
        }
        let session = URLSession(configuration: .default)
        _ = try await session.data(from: URL(string: "https://api.test/api/first")!)
        _ = try await session.data(from: URL(string: "https://api.test/api/second")!)

        XCTAssertEqual(MockURLProtocol.received.count, 2)
        XCTAssertEqual(MockURLProtocol.received[0].value(forHTTPHeaderField: "Cookie"), "guest=guestcookievalue")
        let second = MockURLProtocol.received[1].value(forHTTPHeaderField: "Cookie") ?? ""
        XCTAssertTrue(second.contains("session=abc"), second)
        XCTAssertTrue(second.contains("guest=guestcookievalue"), second)
        XCTAssertEqual(storedCookie("session"), "abc")

        let log = try await exported()
        XCTAssertTrue(log.contains("••••alue"), log)
        XCTAssertFalse(log.contains("guestcookievalue"), log)
    }

    func testRequestsThatOptOutOfCookiesAreLeftAlone() async throws {
        HTTPCookieStorage.shared.setCookie(HTTPCookie(properties: [
            .domain: "api.test", .path: "/", .name: "guest", .value: "1",
        ])!)
        MockURLProtocol.handler = { [unowned self] request in
            respond(headers: ["Set-Cookie": "session=abc; Path=/"], to: request)
        }
        var request = URLRequest(url: URL(string: "https://api.test/plain")!)
        request.httpShouldHandleCookies = false
        _ = try await URLSession(configuration: .default).data(for: request)

        XCTAssertNil(MockURLProtocol.received.first?.value(forHTTPHeaderField: "Cookie"))
        XCTAssertNil(storedCookie("session"))
    }

    func testExplicitCookieHeaderIsKept() async throws {
        HTTPCookieStorage.shared.setCookie(HTTPCookie(properties: [
            .domain: "api.test", .path: "/", .name: "guest", .value: "1",
        ])!)
        MockURLProtocol.handler = { [unowned self] request in respond(to: request) }
        var request = URLRequest(url: URL(string: "https://api.test/own")!)
        request.setValue("mine=2", forHTTPHeaderField: "Cookie")
        _ = try await URLSession(configuration: .default).data(for: request)

        XCTAssertEqual(MockURLProtocol.received.first?.value(forHTTPHeaderField: "Cookie"), "mine=2")
    }

    func testCookiesSetDuringRedirectsAreStoredAndSent() async throws {
        MockURLProtocol.handler = { [unowned self] request in
            if request.url?.path == "/login" {
                return respond(status: 302, headers: ["Location": "/home", "Set-Cookie": "session=abc; Path=/"], to: request)
            }
            return respond(to: request)
        }
        let (_, response) = try await URLSession(configuration: .default).data(from: URL(string: "https://api.test/login")!)

        XCTAssertEqual(response.url?.path, "/home")
        XCTAssertEqual(MockURLProtocol.received.map { $0.url?.path }, ["/login", "/home"])
        XCTAssertEqual(MockURLProtocol.received.last?.value(forHTTPHeaderField: "Cookie"), "session=abc")
        XCTAssertEqual(storedCookie("session"), "abc")
    }

    func testNonHttpSchemesAreIgnored() {
        XCTAssertFalse(StackAuditURLProtocol.canInit(with: URLRequest(url: URL(string: "file:///tmp/a")!)))
        XCTAssertTrue(StackAuditURLProtocol.canInit(with: URLRequest(url: URL(string: "https://api.test")!)))
    }

    func testInvalidCombinationIsRejected() {
        var configuration = StackAudit.Configuration()
        configuration.secrets = .showAfterHandshake()
        XCTAssertThrowsError(try StackAuditBridge.shared.config(options: StackAudit.options(from: configuration)))
        configuration.access = .handshake(publicKey: "key")
        XCTAssertNoThrow(try StackAuditBridge.shared.config(options: StackAudit.options(from: configuration)))
    }

    func testOptionsMapping() {
        var configuration = StackAudit.Configuration()
        configuration.secrets = .mask(extraHeaders: ["X-Session"], extraFields: ["cpf"], allow: ["cookie"])
        configuration.access = .hidden
        configuration.maxBodySize = 10
        let options = StackAudit.options(from: configuration)
        XCTAssertEqual(options.extraHeaders, ["X-Session"])
        XCTAssertEqual(options.extraFields, ["cpf"])
        XCTAssertEqual(options.allowed, ["cookie"])
        XCTAssertEqual(options.maxBodySize, 10)
        XCTAssertEqual(options.access, .hidden)
    }
}

final class KeychainCipherTests: XCTestCase {
    func testSealAndOpenRoundTrip() {
        let cipher = KeychainCipher(key: .init(size: .bits256))
        let plain = Data("secret body".utf8)
        let sealed = cipher.seal(data: plain)
        XCTAssertNotEqual(sealed, plain)
        XCTAssertEqual(cipher.open(data: sealed), plain)
    }

    func testOpenRejectsTamperedData() {
        let cipher = KeychainCipher(key: .init(size: .bits256))
        var sealed = cipher.seal(data: Data("abc".utf8))
        sealed[sealed.count - 1] ^= 0xFF
        XCTAssertEqual(cipher.open(data: sealed), Data())
    }

    func testKeychainKeyIsReused() throws {
        try XCTSkipUnless(KeychainCipher.isKeychainAvailable, "keychain needs a host app entitlement")
        let first = KeychainCipher(service: "io.github.r1b2ns.stackaudit.tests", account: "k")
        let second = KeychainCipher(service: "io.github.r1b2ns.stackaudit.tests", account: "k")
        XCTAssertEqual(second.open(data: first.seal(data: Data("x".utf8))), Data("x".utf8))
    }
}
