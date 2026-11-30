import 'dart:math' as math;
import 'package:http/http.dart' as http;

class QualitySwitcherConfig {
  final List<String> qualities;
  final List<String> matcher;

  const QualitySwitcherConfig({
    this.qualities = const ["360", "480", "720", "1080"],
    this.matcher = const [
      r'^(https?.*[_/])(${Q})\.(mp4|mkv|webm|m3u8?)',
      r'$1${Q}.$3'
    ],
  });
}

class QualityItem {
  final String quality;
  final String url;
  final String size;

  QualityItem(this.quality, this.url, this.size);
}

class QualitySwitcher {
  static const config = QualitySwitcherConfig();

  static Future<List<QualityItem>> getQualities(String url) async {
    final qStr = config.qualities.join('|');
    final pattern = config.matcher[0].replaceAll(r'${Q}', qStr);
    final fullMatcher = RegExp(pattern, caseSensitive: false);

    if (!fullMatcher.hasMatch(url)) return [];

    final videoUrls = config.qualities.map((q) {
      final replaceStr = config.matcher[1].replaceAll(r'${Q}', q);
      return url.replaceFirstMapped(fullMatcher, (match) {
        return replaceStr.replaceAllMapped(RegExp(r'\$(\d)'), (m) {
          final groupIndex = int.parse(m.group(1)!);
          return match.group(groupIndex) ?? '';
        });
      });
    }).toList();

    final futures = videoUrls.map((u) => http.head(Uri.parse(u)).timeout(const Duration(seconds: 3)).catchError((_) => http.Response('', 404)));
    final responses = await Future.wait(futures);

    final results = <QualityItem>[];
    for (var i = 0; i < responses.length; i++) {
      final resp = responses[i];
      if (resp.statusCode >= 200 && resp.statusCode < 400) {
        final contentLength = resp.headers['content-length'] ?? '0';
        final sizeBytes = double.tryParse(contentLength) ?? 0;
        results.add(QualityItem(
          config.qualities[i],
          videoUrls[i],
          _formatBytes(sizeBytes),
        ));
      }
    }

    return results;
  }

  static String _formatBytes(double bytes) {
    const k = 1024;
    if (bytes < k) return "";
    const sizes = ["", "KiB", "MiB", "GiB", "TiB"];
    final i = (math.log(bytes) / math.log(k)).floor();
    final value = bytes / math.pow(k, i);
    final fractionDigits = value < 10 ? 2 : 0;
    return '${value.toStringAsFixed(fractionDigits)} ${sizes[i]}';
  }
}
