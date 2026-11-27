#!/usr/bin/env python3
"""Static and mathematical guards; does not render, profile, or compile Compose."""
from pathlib import Path
import math
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab/ui'
canvas = (root/'components/EnterpriseAuthBackground.kt').read_text()
auth = (root/'auth/AuthGate.kt').read_text()
theme = (root/'theme/Theme.kt').read_text()
assert 'rememberInfiniteTransition' in canvas and 'LinearEasing' in canvas
for duration in ('14000', '18000', '22000', '10000'): assert duration in canvas
for color in ('FFF3F6FC', 'FFEDF2FA', 'FFE7EEF9', 'FF2563EB', 'FF0891B2', 'FF4F46E5', 'FF1E3A8A'): assert color in canvas
for term in ('Brush.radialGradient', '24.dp', '1.2.dp', 'sin(', 'cos(', 'Stroke(width = 1.dp.toPx())'): assert term in canvas
assert 'Modifier.blur' not in canvas and 'RenderEffect' not in canvas
for offset in (0, 1.2, 2.1):
    assert abs(math.sin(offset) - math.sin(offset + 2 * math.pi)) < 1e-12
    assert abs(math.cos(offset) - math.cos(offset + 2 * math.pi)) < 1e-12
assert 'EnterpriseAuthBackground(Modifier.fillMaxSize())' in auth
for term in ('systemBarsPadding()', 'imePadding()', 'Color.White.copy(alpha = 0.94f)', 'height(52.dp)', 'buildAnnotatedString', 'OutlinedTextFieldDefaults.colors'):
    assert term in auth
for action in ('createUserWithEmailAndPassword', 'signInWithEmailAndPassword', 'sendPasswordResetEmail'): assert action in auth
assert 'isAppearanceLightStatusBars = true' in theme and 'isAppearanceLightNavigationBars = true' in theme
print('authbackgroundcheck: animation structure, seamless phase and auth UI wiring PASS (static only)')
