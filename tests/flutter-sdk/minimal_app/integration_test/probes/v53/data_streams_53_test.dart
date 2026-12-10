// Data Streams (preview): 5.3.0-rc.5, native only. This file's types do not
// exist on older lines, so it lives in the v53 directory. The guard messages
// and the enum values are the probe's own assertions.
//
// The whole Data Streams surface is @experimental; this file opts out.
// ignore_for_file: experimental_member_use
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:ditto_live/ditto_live.dart';
import 'package:flutter_test/flutter_test.dart';

import '../harness.dart';

/// The system parameter that turns Data Streams on. Read once, by Ditto.open.
const _streamsParam = {'ngn_data_streams_enabled': true};

// snippet:start flutter-data-streams-1
/// Opens Ditto with the preview Data Streams system parameter. The parameter
/// is read once, at open: setting it later has no effect.
Future<Ditto> openWithStreams(DittoConfig config) async {
  return Ditto.open(
    DittoConfig(
      databaseID: config.databaseID,
      connect: config.connect,
      persistenceDirectory: config.persistenceDirectory,
      systemParameters: {
        ...config.systemParameters,
        'ngn_data_streams_enabled': true,
      },
    ),
  );
}
// snippet:end flutter-data-streams-1

Uint8List _bytes(String text) => Uint8List.fromList(utf8.encode(text));

/// Opens a peer in its own temporary directory, with Data Streams enabled,
/// every peer-to-peer transport off, and sync stopped; [body] configures
/// transports and starts sync itself. Always closes the instance and deletes
/// the directory afterwards.
Future<void> _withStreamsPeer(
  WidgetTester t,
  Future<void> Function(Ditto ditto) body, {
  Map<String, Object> systemParameters = _streamsParam,
}) async {
  expect(license, isNotEmpty);
  await Ditto.init();
  if (!probeDefaultLogging) DittoLogger.isEnabled = false;
  final directory = await Directory.systemTemp.createTemp('ditto_probe_');
  final ditto = await Ditto.open(
    DittoConfig(
      persistenceDirectory: directory.path,
      systemParameters: systemParameters,
    ),
  );
  try {
    ditto.setOfflineOnlyLicenseToken(license);
    disablePeerToPeer(ditto);
    await body(ditto);
  } finally {
    await ditto.close();
    try {
      await directory.delete(recursive: true);
    } on FileSystemException {
      // Best-effort, like the harness: the probe's own assertions have run.
    }
  }
}

void _listenForPeers(Ditto ditto, int port) {
  ditto.updateTransportConfig((config) {
    config.listen.tcp
      ..isEnabled = true
      ..interfaceIP = '127.0.0.1'
      ..port = port;
  });
}

void _connectToPeer(Ditto ditto, String hostAndPort) {
  ditto.updateTransportConfig((config) {
    config.connect.tcpServers.add(hostAndPort);
  });
}

const _peerTimeout = Duration(seconds: 30);

void main() {
  ensureProbeBinding();

  testWidgets('the guard message names both requirements', (t) async {
    // No system parameter and sync not started: the first Data Streams
    // operation throws, naming the parameter and the sync session.
    await withDitto(t, (ditto) async {
      final error = _catchSync(
        () =>
            ditto.dataStreams.bindTopic('sensor_data', onNewCandidate: (_) {}),
      );
      expect(error, isA<DittoException>());
      expect('$error', contains('ngn_data_streams_enabled'));
      expect('$error', contains('active sync session'));
    });
  });

  testWidgets('the parameter alone is not enough without sync', (t) async {
    await _withStreamsPeer(t, (ditto) async {
      final error = _catchSync(
        () =>
            ditto.dataStreams.bindTopic('sensor_data', onNewCandidate: (_) {}),
      );
      expect(error, isA<DittoException>());
      expect('$error', contains('active sync session'));
    });
  });

  testWidgets('closed instances and endpoints report use-after-close', (
    t,
  ) async {
    await _withStreamsPeer(t, (ditto) async {
      final endpoint = ditto.dataStreams;
      await ditto.close();
      // The getter itself throws DittoClosedException once Ditto is closed…
      expect(() => ditto.dataStreams, throwsA(isA<DittoClosedException>()));
      // …but an endpoint held from before the close throws a use-after-close
      // DittoException instead.
      final error = _catchSync(
        () => endpoint.bindTopic('sensor_data', onNewCandidate: (_) {}),
      );
      expect('$error', contains('DataStreamsEndpoint after it was closed'));
    });
  });

  testWidgets('two peers stream bytes over a bound topic', (t) async {
    final port = await freeLoopbackPort();
    await _withStreamsPeer(t, (listener) async {
      await _withStreamsPeer(t, (connector) async {
        _listenForPeers(listener, port);
        _connectToPeer(connector, '127.0.0.1:$port');
        final listenerKey = listener.presence.graph.localPeer.peerKey;
        listener.sync.start();
        connector.sync.start();

        final received = <List<int>>[];
        final replies = <List<int>>[];
        final serverStreams = <DataStream>{};
        // snippet:start flutter-data-streams-2
        final acceptor = listener.dataStreams.bindTopic(
          'sensor_data',
          reliability: DataStreamReliability.reliable,
          onNewCandidate: (candidate) {
            // Open inside the callback: the candidate is closed when the
            // callback returns, but the stream is parented to the endpoint.
            late final DataStream stream;
            stream = candidate.open(
              onReceive: (inbound) {
                received.add(inbound.payload);
                // Reply only after the connecting peer has sent: a message
                // sent right after opening can be lost, even when reliable.
                unawaited(
                  stream
                      .send(_bytes('ack'))
                      .then<void>((_) {}, onError: (Object _, StackTrace _) {}),
                );
              },
            );
            serverStreams.add(stream);
          },
        );
        // snippet:end flutter-data-streams-2

        // Connect (retrying while the receiver finishes binding), then send:
        // the connecting peer can send as soon as connect returns.
        final clientStream = await _connectStream(
          connector,
          listenerKey,
          'sensor_data',
          onReceive: (inbound) => replies.add(inbound.payload),
        );
        final status = await clientStream.send(_bytes('hello'));
        expect(status, DataStreamSendStatus.sent);

        try {
          await waitUntil(() => received.isNotEmpty, timeout: _peerTimeout);
          expect(utf8.decode(received.first), 'hello');
          await waitUntil(() => replies.isNotEmpty, timeout: _peerTimeout);
          expect(utf8.decode(replies.first), 'ack');
          expect(acceptor.topic, 'sensor_data');
          expect(acceptor.reliability, DataStreamReliability.reliable);
          expect(clientStream.topic, 'sensor_data');
          expect(clientStream.maxSendSize, greaterThan(0));
        } finally {
          acceptor.close();
          for (final stream in serverStreams) {
            stream.close();
          }
          await clientStream.closeAndWait();
        }
      });
    });
  });
}

/// Connects [ditto] to [peerKey] on [topic], retrying while the receiver is
/// still starting up: presence proves a peer is near, not that it has bound
/// the topic yet. [onReceive] collects the peer's payloads.
Future<DataStream> _connectStream(
  Ditto ditto,
  String peerKey,
  String topic, {
  required void Function(DataStreamInbound inbound) onReceive,
}) async {
  for (var attempt = 1; ; attempt++) {
    try {
      return await ditto.dataStreams.connect<DataStream>(
        peerKey: peerKey,
        topic: topic,
        reliability: DataStreamReliability.reliable,
        timeoutMs: 5000,
        continuation: (candidate) => candidate.open(onReceive: onReceive),
      );
    } catch (error) {
      if (attempt >= 5) rethrow;
      await Future<void>.delayed(const Duration(milliseconds: 300));
    }
  }
}

Object? _catchSync(void Function() action) {
  try {
    action();
    return null;
  } catch (error) {
    return error;
  }
}
