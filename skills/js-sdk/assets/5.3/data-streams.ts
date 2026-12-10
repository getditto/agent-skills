import type {
  DataStream,
  DataStreamSendStatus,
  DataStreamStatus,
  DataStreamsAcceptor,
  Ditto,
} from '@dittolive/ditto';

/** Owns one native React Native topic acceptor and every stream it opens. */
export class SensorReceiverSession {
  readonly streams = new Set<DataStream>();
  readonly acceptor: DataStreamsAcceptor;
  closed = false;

  constructor(ditto: Ditto, onReading: (reading: Uint8Array) => void) {
    this.acceptor = ditto.dataStreams.bindTopic('sensor_data', candidate => {
      if (this.closed) return;
      const stream = candidate.open({
        onReceive: inbound => {
          // Inbound and its payload are callback-scoped; copy retained bytes.
          onReading(inbound.payload.slice());
        },
      });
      this.streams.add(stream);
      const release = () => {
        this.streams.delete(stream);
        stream.close();
      };
      void stream.waitUntilClosed().then(release, release);
    }, { reliability: 'reliable' });
  }

  close(): void {
    if (this.closed) return;
    this.closed = true;
    // Closing the acceptor stops new connections but does not close open streams.
    this.acceptor.close();
    for (const stream of this.streams) stream.close();
    this.streams.clear();
  }
}

/** Connects once and reuses one reliable stream for many sensor readings. */
export class SensorSenderSession {
  closing: Promise<DataStreamStatus> | undefined;

  constructor(readonly stream: DataStream) {}

  static connect(
    ditto: Ditto,
    receiverPeerKey: string,
    signal?: AbortSignal,
  ): Promise<SensorSenderSession> {
    return ditto.dataStreams.connect(receiverPeerKey, 'sensor_data', candidate => {
      // The opened stream survives the continuation-scoped candidate.
      return new SensorSenderSession(candidate.open());
    }, { reliability: 'reliable', timeoutMs: 10_000, signal });
  }

  send(reading: Uint8Array): Promise<DataStreamSendStatus> {
    if (reading.length > this.stream.maxSendSize) {
      throw new RangeError('reading exceeds maxSendSize');
    }
    // 'sent' is transport status, not an application-level acknowledgement.
    return this.stream.send(reading);
  }

  closeAndWait(): Promise<DataStreamStatus> {
    return this.closing ??= this.stream.closeAndWait();
  }

  close(): void {
    // React effect cleanup is synchronous; start graceful closure immediately.
    void this.closeAndWait().catch(() => {});
  }
}
