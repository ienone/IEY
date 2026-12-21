import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

/// Use the body font size as the reference for nonlinear system text scaling.
double bodyTextScale(BuildContext context) =>
    MediaQuery.textScalerOf(context).scale(14) / 14;

/// Keep standard hit targets and breakpoints when text is scaled down.
double layoutTextScale(BuildContext context) =>
    math.max(1, bodyTextScale(context));
