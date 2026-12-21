import 'package:material_ui/material_ui.dart';

import '../design/iey_ink.dart';
import '../design/moving_label.dart';

/// The grouped cover / portrait rows shared by profiles and song details.
class ResultRow extends StatelessWidget {
  const ResultRow({
    super.key,
    required this.leading,
    required this.title,
    required this.subtitle,
    required this.index,
    required this.length,
    this.onTap,
  });

  final Widget leading;
  final String title, subtitle;
  final int index, length;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context), c = t.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 2),
      child: Material(
        color: c.surfaceContainer,
        clipBehavior: Clip.antiAlias,
        borderRadius: BorderRadius.vertical(
          top: Radius.circular(index == 0 ? 16 : 4),
          bottom: Radius.circular(index == length - 1 ? 16 : 4),
        ),
        child: IeyInk(
          artwork: true,
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            child: Row(
              spacing: 12,
              children: [
                leading,
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      MovingLabel(
                        title,
                        hoverOnly: true,
                        style: t.textTheme.titleSmall,
                        maxLines: 2,
                      ),
                      Text(
                        subtitle,
                        style: t.textTheme.bodySmall?.copyWith(
                          color: c.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
