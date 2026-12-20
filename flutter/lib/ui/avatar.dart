import 'package:material_ui/material_ui.dart';

import 'design.dart';
import 'glyph.dart';

class AccountAvatar extends StatelessWidget {
  const AccountAvatar(
    this.url, {
    super.key,
    required this.size,
    this.border,
    this.name,
  });
  final String? url, name;
  final double size;
  final Color? border;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final image = url?.isNotEmpty == true;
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
                      style: TextStyle(
                        color: colors.onSecondaryContainer,
                        fontSize: size * .28,
                      ),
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
