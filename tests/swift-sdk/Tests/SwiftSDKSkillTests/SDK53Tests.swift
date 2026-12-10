#if DITTO_53
import Foundation
import Darwin
import Testing
import DittoSwift
@testable import SkillSupport

/// A loopback HTTP endpoint that accepts an authentication request and delays its
/// response. No Portal URL or real credential is involved. POSIX sockets are used
/// instead of NWListener because the latter cannot bind an ephemeral port in the
/// command-line test host on every supported macOS version.
private final class DelayedAuthServer: @unchecked Sendable {
    private let listener: Int32
    private let queue = DispatchQueue(label: "swift-sdk-53-auth-server")
    private let statusCode: Int
    let requests = DeliveryRecorder<String>()

    init(statusCode: Int) throws {
        self.statusCode = statusCode
        let descriptor = socket(AF_INET, SOCK_STREAM, 0)
        guard descriptor >= 0 else { throw Self.socketError("socket") }
        var reuse: Int32 = 1
        _ = setsockopt(descriptor, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))
        var address = sockaddr_in()
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = 0
        address.sin_addr = in_addr(s_addr: inet_addr("127.0.0.1"))
        let bound = withUnsafePointer(to: &address) { pointer in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                bind(descriptor, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bound == 0, listen(descriptor, 2) == 0 else {
            let error = Self.socketError("bind/listen")
            close(descriptor)
            throw error
        }
        self.listener = descriptor
    }

    func start() throws -> URL {
        var address = sockaddr_in()
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        let result = withUnsafeMutablePointer(to: &address) { pointer in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                getsockname(listener, $0, &length)
            }
        }
        guard result == 0 else { throw Self.socketError("getsockname") }
        queue.async { [self] in serve() }
        return try #require(URL(string: "http://127.0.0.1:\(UInt16(bigEndian: address.sin_port))"))
    }

    private func serve() {
        while true {
            let client = accept(listener, nil, nil)
            guard client >= 0 else { return } // cancel() closes the listener.
            handle(client)
        }
    }

    private func handle(_ client: Int32) {
        defer { close(client) }
        var requestData = Data()
        var buffer = [UInt8](repeating: 0, count: 65_536)
        while !requestData.contains(Data("\r\n\r\n".utf8)) {
            let count = read(client, &buffer, buffer.count)
            guard count > 0 else { return }
            requestData.append(contentsOf: buffer[..<count])
        }
        let request = String(data: requestData, encoding: .utf8) ?? ""
        requests.record(request.components(separatedBy: "\r\n").first ?? "empty request")
        let isChallenge = request.contains("/_ditto/auth/challenge")
        let body = Data((isChallenge
            ? #"{"token":"eyJ0eXAiOiJKV1QiLCJhbGciOiJFUzI1NiJ9.eyJkaXR0b192ZXIiOiIxIiwiaXNzIjoiMSIsImF1ZCI6WyJjaGFsbGVuZ2UiXSwibmJmIjowLCJleHAiOjQxMDI0NDQ4MDAsIm5fYjY0IjoiQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQT0ifQ.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}"#
            : #"{"result":"failure","reason":"InvalidCredentials","description":"rejected","clientInfo":{"reason":"expired"}}"#).utf8)
        let status = isChallenge ? "200 OK" : "\(statusCode) Test Response"
        let response = "HTTP/1.1 \(status)\r\nContent-Type: application/json\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
        if !isChallenge { Thread.sleep(forTimeInterval: 0.5) }
        let bytes = Array(response.utf8) + Array(body)
        var offset = 0
        while offset < bytes.count {
            let written = bytes.withUnsafeBytes { pointer in
                write(client, pointer.baseAddress!.advanced(by: offset), bytes.count - offset)
            }
            guard written > 0 else { return }
            offset += written
        }
    }

    func cancel() {
        shutdown(listener, SHUT_RDWR)
        close(listener)
    }

    private static func socketError(_ operation: String) -> NSError {
        NSError(domain: "SDK53Tests.DelayedAuthServer", code: Int(errno), userInfo: [
            NSLocalizedDescriptionKey: "\(operation): \(String(cString: strerror(errno)))",
        ])
    }
}

@Suite("SDK 5.3 subscription, store and authentication behavior")
struct SDK53Tests {
    private struct CarFilter: Codable { let minimum: Int }

    @Test("subscription priorities default, round-trip, cancel and replace")
    func subscriptionPriorities() async throws {
        let peer = try await TestPeer.open()
        defer { peer.tearDown() }
        var handles: [DittoSyncSubscription] = []
        defer { handles.forEach { $0.cancel() } }

        let query = "SELECT * FROM cars WHERE mileage > :minimum"
        let defaultSubscription = try peer.ditto.sync.registerSubscription(
            query: query, arguments: ["minimum": 100]
        )
        handles.append(defaultSubscription)
        #expect(defaultSubscription.priority == .normal)

        var options = DittoSyncSubscriptionOptions()
        #expect(options.priority == nil)
        for priority in [DittoSyncSubscriptionPriority.high, .normal, .low, .bulk] {
            options.priority = priority
            let subscription = try peer.ditto.sync.registerSubscription(
                query: query, arguments: ["minimum": 100], options: options
            )
            handles.append(subscription)
            #expect(subscription.priority == priority)
            #expect(peer.ditto.sync.subscriptions.contains(subscription))
        }

        // The Codable overload accepts the same options value as the dictionary form.
        let typed = try peer.ditto.sync.registerSubscription(
            query: query, arguments: CarFilter(minimum: 100),
            options: DittoSyncSubscriptionOptions(priority: .high)
        )
        handles.append(typed)
        #expect(typed.priority == .high)

        // Priority changes are replacement registrations, not mutation of a live handle.
        typed.cancel()
        #expect(typed.isCancelled)
        #expect(!peer.ditto.sync.subscriptions.contains(typed))
        let replacement = try peer.ditto.sync.registerSubscription(
            query: query, arguments: CarFilter(minimum: 100),
            options: DittoSyncSubscriptionOptions(priority: .low)
        )
        handles.append(replacement)
        #expect(replacement.priority == .low)
        #expect(peer.ditto.sync.subscriptions.contains(replacement))
    }

    @Test("execute yields its main-actor caller while a write transaction holds the store lock")
    @MainActor
    func executeDoesNotBlockCaller() async throws {
        let peer = try await TestPeer.open()
        defer { peer.tearDown() }
        let ditto = peer.ditto
        let started = DeliveryRecorder<Bool>()
        let release = DeliveryRecorder<Bool>()

        let transaction = Task.detached {
            try await ditto.store.transaction(hint: "sdk-53-nonblocking-execute") { _ in
                started.record(true)
                _ = try await firstElement(of: release.stream)
                return DittoTransactionCompletionAction.commit
            }
        }
        _ = try await firstElement(of: started.stream)

        let ticks = DeliveryRecorder<Bool>()
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + 0.1, repeating: .milliseconds(10))
        timer.setEventHandler { ticks.record(true) }
        timer.resume()

        // The watchdog is also what makes this probe safe against the pre-5.3 behavior:
        // if the invocation blocks the main thread, the transaction is still released.
        let watchdog = Task.detached {
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            release.record(true)
        }
        defer {
            release.record(true)
            watchdog.cancel()
            timer.cancel()
            transaction.cancel()
        }

        let result = try await ditto.store.execute(
            query: "INSERT INTO cars DOCUMENTS ({'_id':'nonblocking','make':'Toyota'})"
        )
        #expect(result.mutatedDocumentIDs().count == 1)
        #expect(!ticks.deliveries.isEmpty,
                "the main queue did not run while execute waited for the write transaction")
        release.record(true)
        _ = try await transaction.value
    }

    @Test("async login yields its main-actor caller and classifies rejected credentials")
    @MainActor
    func loginDoesNotBlockCaller() async throws {
        let server = try DelayedAuthServer(statusCode: 401)
        let url = try server.start()
        defer { server.cancel() }
        let directory = TestPeer.makeTemporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let ditto = try await Ditto.open(config: DittoConfig(
            databaseID: SkillTestEnvironment.databaseID,
            connect: .server(url: url), persistenceDirectory: directory
        ))
        let auth = try #require(ditto.auth)

        let ticks = DeliveryRecorder<Bool>()
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + 0.1, repeating: .milliseconds(10))
        timer.setEventHandler { ticks.record(true) }
        timer.resume()
        defer { timer.cancel() }

        do {
            _ = try await auth.login(token: "invalid-test-token", provider: .development)
            Issue.record("expected the loopback authentication endpoint to reject the token")
        } catch let error as DittoError {
            guard case .authenticationError(let reason) = error else {
                Issue.record("expected an authentication error, got \(error)")
                return
            }
            guard case .credentialsRejected(_, let clientInfoJSON) = reason else {
                Issue.record("expected credentialsRejected, got \(reason); requests: \(server.requests.deliveries)")
                return
            }
            #expect(clientInfoJSON?.contains("expired") == true)
        }
        #expect(!ticks.deliveries.isEmpty,
                "the main queue did not run while login waited for the HTTP response")
    }

    @Test("an unreachable login server is retryableOrUnknown with no webhook client info")
    func loginClassifiesUnreachableServer() async throws {
        let directory = TestPeer.makeTemporaryDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let ditto = try await Ditto.open(config: DittoConfig(
            databaseID: SkillTestEnvironment.databaseID,
            connect: .server(url: try #require(URL(string: "http://127.0.0.1:1"))),
            persistenceDirectory: directory
        ))
        let auth = try #require(ditto.auth)

        do {
            _ = try await auth.login(token: "invalid-test-token", provider: .development)
            Issue.record("expected login to an unreachable loopback port to fail")
        } catch let error as DittoError {
            guard case .authenticationError(let reason) = error else {
                Issue.record("expected an authentication error, got \(error)")
                return
            }
            guard case .retryableOrUnknown(_, let clientInfoJSON) = reason else {
                Issue.record("expected retryableOrUnknown, got \(reason)")
                return
            }
            #expect(clientInfoJSON == nil)
        }
    }
}
#endif
