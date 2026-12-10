import {
  Ditto,
  DittoConfig,
  type DataStreamCandidate,
  type DataStreamsReliability,
} from '@dittolive/ditto';
import { SensorReceiverSession, SensorSenderSession } from '../.generated/5.3/data-streams';

// Compile the real RC declarations used by the native React Native example.
export function dataStreamsConfiguration(databaseID: string): DittoConfig {
  return new DittoConfig({
    databaseID,
    connect: { mode: 'smallPeersOnly' },
    systemParameters: { ngn_data_streams_enabled: true },
  });
}

export async function typecheckDataStreams(ditto: Ditto, peerKey: string, signal: AbortSignal) {
  ditto.sync.start();
  const receiver = new SensorReceiverSession(ditto, bytes => bytes.byteLength);
  const reliability: DataStreamsReliability = receiver.acceptor.reliability;
  const sender = await SensorSenderSession.connect(ditto, peerKey, signal);
  const status = await sender.send(new Uint8Array([1]));
  await sender.closeAndWait();
  receiver.close();
  return { reliability, status };
}

export function takeCandidate(candidate: DataStreamCandidate<'allowed'>) {
  const owned: DataStreamCandidate<'allowed'> = candidate.take();
  owned.close();
}
