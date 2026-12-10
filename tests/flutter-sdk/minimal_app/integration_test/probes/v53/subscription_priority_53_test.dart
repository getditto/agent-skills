// SyncSubscriptionOptions and SyncSubscriptionPriority: 5.3.0-rc.5 only.
// The priority getter and the four values are the probe's own assertions.
import 'package:ditto_live/ditto_live.dart';
import 'package:flutter_test/flutter_test.dart';

import '../harness.dart';

// snippet:start flutter-sync-5
/// Syncs the cars of [color] with the requested [priority] until the returned
/// subscription is cancelled. Omit the priority for Ditto's default.
SyncSubscription subscribeToCarsWithPriority(
  Ditto ditto,
  String color,
  SyncSubscriptionPriority priority,
) => ditto.sync.registerSubscription(
  'SELECT * FROM cars WHERE color = :color',
  arguments: {'color': color},
  options: SyncSubscriptionOptions(priority: priority),
);
// snippet:end flutter-sync-5

void main() {
  ensureProbeBinding();

  testWidgets('priorities round-trip through the registry', (t) async {
    await withDitto(t, (ditto) async {
      expect(SyncSubscriptionPriority.values.map((p) => p.name), [
        'high',
        'normal',
        'low',
        'bulk',
      ]);
      for (final priority in SyncSubscriptionPriority.values) {
        final subscription = subscribeToCarsWithPriority(
          ditto,
          'blue',
          priority,
        );
        expect(subscription.priority, priority, reason: '$priority');
        expect(ditto.sync.subscriptions, contains(subscription));
        subscription.cancel();
      }
    });
  });

  testWidgets('the default priority is normal', (t) async {
    await withDitto(t, (ditto) async {
      final subscription = ditto.sync.registerSubscription(
        'SELECT * FROM cars WHERE color = :color',
        arguments: {'color': 'blue'},
      );
      expect(subscription.priority, SyncSubscriptionPriority.normal);
      subscription.cancel();
    });
  });
}
