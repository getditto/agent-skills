// The 5.3.0-rc.5+ Flutter Web probes, a separate `flutter drive` target
// because the Data Streams types do not exist on older lines (version-gated
// code is split by file, never by `skip:`):
//
//   tests/flutter-sdk/scripts/run-fixture.sh minimal_app chrome 5.3 \
//     integration_test/web/web_53_test.dart
import 'groups/data_streams_probes.dart';
import 'web_harness.dart';

void main() {
  ensureWebProbeBinding();
  dataStreamsProbes();
}
