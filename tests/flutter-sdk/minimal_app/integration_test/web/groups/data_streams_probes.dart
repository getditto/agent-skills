// Data Streams on Flutter Web: 5.3.0-rc.5 only (the types do not exist on
// older lines, so this group is never imported by web_all_test.dart). The
// types are exported for source compatibility; every operation throws
// UnsupportedError because the JavaScript SDK does not implement them.
//
// The Data Streams surface is @experimental; this file opts out.
// ignore_for_file: experimental_member_use
import 'package:flutter_test/flutter_test.dart';

import '../web_harness.dart';

const _unsupported =
    'sync UnsupportedError: Ditto Data Streams are not '
    'supported by the JavaScript Ditto SDK.';

void dataStreamsProbes() {
  testWidgets('dataStreams.bindTopic throws UnsupportedError', (t) async {
    await withWebDitto((ditto) async {
      final outcome = await outcomeOf(() {
        return ditto.dataStreams.bindTopic(
          'sensor_data',
          onNewCandidate: (_) {},
        );
      });
      record('dataStreams.bindTopic', outcome);
      expect(outcome, _unsupported);
    });
  });

  testWidgets('dataStreams.connect throws UnsupportedError', (t) async {
    await withWebDitto((ditto) async {
      final outcome = await outcomeOf(() {
        return ditto.dataStreams.connect<void>(
          peerKey: 'peer',
          topic: 'sensor_data',
          continuation: (candidate) => null,
        );
      });
      record('dataStreams.connect', outcome);
      expect(outcome, _unsupported);
    });
  });

  testWidgets('closing the web endpoint is a no-op', (t) async {
    await withWebDitto((ditto) async {
      final endpoint = ditto.dataStreams;
      final outcome = await outcomeOfVoid(endpoint.close);
      record('dataStreams.close', outcome);
      expect(outcome, 'ok');
    });
  });
}
