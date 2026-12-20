import 'package:material_ui/material_ui.dart';

import 'glyph.dart';
import 'theme.dart';

class AccountAvatar extends StatelessWidget {
  const AccountAvatar(
    this.url, {
    super.key,
    required this.size,
    this.border,
    this.name,
    this.initialStyle,
  });
  final String? url, name;
  final double size;
  final Color? border;
  final TextStyle? initialStyle;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final image = url?.trim().isNotEmpty == true;
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: colors.secondaryContainer,
      ),
      foregroundDecoration: border == null
          ? null
          : BoxDecoration(
              shape: BoxShape.circle,
              border: Border.all(color: border!, width: 2),
            ),
      child: image
          ? Artwork(
              url,
              memoryOnly: true,
              size: size,
              radius: size / 2,
              decodePixels: name != null ? 304 : null,
              placeholder: Icon(
                Glyph.profile,
                size: size * .5,
                color: colors.onSecondaryContainer,
              ),
            )
          : Center(
              child: name?.isNotEmpty == true
                  ? Text(
                      name!.characters.first,
                      style: (initialStyle ?? TextStyle(fontSize: size * .28))
                          .copyWith(color: colors.onSecondaryContainer),
                    )
                  : Icon(
                      Glyph.profile,
                      size: size * .5,
                      color: colors.onSecondaryContainer,
                    ),
            ),
    );
  }
}
