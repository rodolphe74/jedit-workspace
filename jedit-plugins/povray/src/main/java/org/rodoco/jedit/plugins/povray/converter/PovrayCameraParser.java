package org.rodoco.jedit.plugins.povray.converter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gjt.sp.util.Log;

public final class PovrayCameraParser {

	public enum CameraType {
		PERSPECTIVE, ORTHOGRAPHIC, FISHEYE, ULTRA_WIDE_ANGLE, OMNIMAX, PANORAMIC, CYLINDER, SPHERICAL
	}

	public static final class Vec3 {
		public final double x;
		public final double y;
		public final double z;

		public Vec3(double x, double y, double z) {
			this.x = x;
			this.y = y;
			this.z = z;
		}

		public Vec3 add(Vec3 o) {
			return new Vec3(x + o.x, y + o.y, z + o.z);
		}

		public Vec3 sub(Vec3 o) {
			return new Vec3(x - o.x, y - o.y, z - o.z);
		}

		public Vec3 scale(double s) {
			return new Vec3(x * s, y * s, z * s);
		}

		public Vec3 mul(Vec3 o) {
			return new Vec3(x * o.x, y * o.y, z * o.z);
		}

		public double dot(Vec3 o) {
			return x * o.x + y * o.y + z * o.z;
		}

		public Vec3 cross(Vec3 o) {
			return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
		}

		public double length() {
			return Math.sqrt(x * x + y * y + z * z);
		}

		public Vec3 normalize() {
			double len = length();
			if (len < 1e-12) {
				return new Vec3(0.0, 0.0, 1.0);
			}
			return new Vec3(x / len, y / len, z / len);
		}
	}

	public static final class CameraSpec {
		public final CameraType type;
		public final Vec3 location;
		public final Vec3 right;
		public final Vec3 up;
		public final Vec3 direction;
		public final Vec3 sky;
		public final Vec3 lookAt;
		public final boolean hasLookAt;
		public final boolean rightUsesAspectRatio;
		public final boolean upUsesAspectRatio;
		public final Double angleHorizontalDeg;
		public final Double angleVerticalDeg;
		public final int cylinderType;
		public final double[] matrix12; // row-major 4x3 (x, y, z, t)

		public CameraSpec(CameraType type, Vec3 location, Vec3 right, Vec3 up, Vec3 direction, Vec3 sky, Vec3 lookAt,
				boolean hasLookAt, boolean rightUsesAspectRatio, boolean upUsesAspectRatio, Double angleHorizontalDeg,
				Double angleVerticalDeg, int cylinderType, double[] matrix12) {
			this.type = type;
			this.location = location;
			this.right = right;
			this.up = up;
			this.direction = direction;
			this.sky = sky;
			this.lookAt = lookAt;
			this.hasLookAt = hasLookAt;
			this.rightUsesAspectRatio = rightUsesAspectRatio;
			this.upUsesAspectRatio = upUsesAspectRatio;
			this.angleHorizontalDeg = angleHorizontalDeg;
			this.angleVerticalDeg = angleVerticalDeg;
			this.cylinderType = cylinderType;
			this.matrix12 = matrix12;
		}

		public static CameraSpec defaultCamera() {
			return new CameraSpec(CameraType.PERSPECTIVE, new Vec3(0.0, 2.0, -6.0), new Vec3(4.0 / 3.0, 0.0, 0.0),
					new Vec3(0.0, 1.0, 0.0), new Vec3(0.0, 0.0, 1.0), new Vec3(0.0, 1.0, 0.0), new Vec3(0.0, 0.0, 0.0),
					true, true, false, 45.0, null, 1, null);
		}

		public CameraBasis computeBasis(double aspectRatio) {
			double safeAspect = (aspectRatio > 1e-6) ? aspectRatio : (4.0 / 3.0);
			Vec3 pos = location;
			Vec3 dir = direction;
			Vec3 upVec = up;
			Vec3 rightVec = right;
			Vec3 skyVec = sky.normalize();

			if (rightUsesAspectRatio) {
				rightVec = new Vec3(safeAspect, 0.0, 0.0);
			}
			if (upUsesAspectRatio) {
				upVec = new Vec3(0.0, 1.0 / safeAspect, 0.0);
			}

			if (hasLookAt) {
				Vec3 forward = lookAt.sub(pos);
				double dirLen = Math.max(1e-6, dir.length());
				if (forward.length() > 1e-9) {
					Vec3 zAxis = forward.normalize();
					Vec3 xAxis = skyVec.cross(zAxis);
					if (xAxis.length() < 1e-6) {
						xAxis = new Vec3(1.0, 0.0, 0.0);
					} else {
						xAxis = xAxis.normalize();
					}
					Vec3 yAxis = zAxis.cross(xAxis)
						.normalize();

					double rLen = Math.max(1e-6, rightVec.length());
					double uLen = Math.max(1e-6, upVec.length());
					rightVec = xAxis.scale(rLen);
					upVec = yAxis.scale(uLen);
					dir = zAxis.scale(dirLen);
				}
			}

			if (angleHorizontalDeg != null && angleHorizontalDeg > 0.0 && angleHorizontalDeg < 179.0) {
				double halfRad = Math.toRadians(angleHorizontalDeg * 0.5);
				double dirLen = Math.max(1e-6, dir.length());
				double desiredRightLen = 2.0 * dirLen * Math.tan(halfRad);
				double currentRightLen = Math.max(1e-6, rightVec.length());
				rightVec = rightVec.scale(desiredRightLen / currentRightLen);

				if (angleVerticalDeg != null && angleVerticalDeg > 0.0 && angleVerticalDeg < 179.0) {
					double vHalfRad = Math.toRadians(angleVerticalDeg * 0.5);
					double desiredUpLen = 2.0 * dirLen * Math.tan(vHalfRad);
					double currentUpLen = Math.max(1e-6, upVec.length());
					upVec = upVec.scale(desiredUpLen / currentUpLen);
				} else {
					double currentUpLen = Math.max(1e-6, upVec.length());
					double desiredUpLen = desiredRightLen / safeAspect;
					upVec = upVec.scale(desiredUpLen / currentUpLen);
				}
			}

			if (matrix12 != null) {
				pos = applyMatrix12(pos, matrix12);
				dir = applyMatrix12Linear(dir, matrix12);
				rightVec = applyMatrix12Linear(rightVec, matrix12);
				upVec = applyMatrix12Linear(upVec, matrix12);
			}

			Vec3 forwardUnit = dir.normalize();
			Vec3 rightUnit = rightVec.normalize();
			Vec3 upUnit = upVec.normalize();
			return new CameraBasis(this, pos, rightUnit, upUnit, forwardUnit, rightVec.length(), upVec.length(),
					dir.length());
		}

		private static Vec3 applyMatrix12(Vec3 v, double[] m) {
			return new Vec3(v.x * m[0] + v.y * m[3] + v.z * m[6] + m[9], v.x * m[1] + v.y * m[4] + v.z * m[7] + m[10],
					v.x * m[2] + v.y * m[5] + v.z * m[8] + m[11]);
		}

		private static Vec3 applyMatrix12Linear(Vec3 v, double[] m) {
			return new Vec3(v.x * m[0] + v.y * m[3] + v.z * m[6], v.x * m[1] + v.y * m[4] + v.z * m[7],
					v.x * m[2] + v.y * m[5] + v.z * m[8]);
		}
	}

	public static final class CameraBasis {
		public final CameraSpec spec;
		public final Vec3 eye;
		public final Vec3 rightAxis;
		public final Vec3 upAxis;
		public final Vec3 forwardAxis;
		public final double rightWidth;
		public final double upHeight;
		public final double focalLength;

		public CameraBasis(CameraSpec spec, Vec3 eye, Vec3 rightAxis, Vec3 upAxis, Vec3 forwardAxis, double rightWidth,
				double upHeight, double focalLength) {
			this.spec = spec;
			this.eye = eye;
			this.rightAxis = rightAxis;
			this.upAxis = upAxis;
			this.forwardAxis = forwardAxis;
			this.rightWidth = rightWidth;
			this.upHeight = upHeight;
			this.focalLength = focalLength;
		}
	}

	private static final class ParsedCameraFields {
		CameraType type = CameraType.PERSPECTIVE;
		boolean hasType = false;
		Vec3 location = new Vec3(0.0, 0.0, 0.0);
		Vec3 right = new Vec3(4.0 / 3.0, 0.0, 0.0);
		Vec3 up = new Vec3(0.0, 1.0, 0.0);
		Vec3 direction = new Vec3(0.0, 0.0, 1.0);
		Vec3 sky = new Vec3(0.0, 1.0, 0.0);
		Vec3 lookAt = new Vec3(0.0, 0.0, 0.0);
		boolean hasLookAt = false;
		boolean rightUsesAspectRatio = false;
		boolean upUsesAspectRatio = false;
		Double angleH = null;
		Double angleV = null;
		int cylinderType = 1;
		double[] matrix12 = null;
		final List<TransformOp> transforms = new ArrayList<TransformOp>();
	}

	private PovrayCameraParser() {
	}

	public static void logCameraInfo(CameraSpec spec) {
		if (spec == null) {
			Log.log(Log.WARNING, PovrayCameraParser.class, "[POV-Ray OBJ Import] CameraSpec is null");
			return;
		}
		String angleInfo = (spec.angleHorizontalDeg != null)
				? (spec.angleVerticalDeg != null
						? String.format(Locale.ROOT, "%.2f x %.2f deg", spec.angleHorizontalDeg, spec.angleVerticalDeg)
						: String.format(Locale.ROOT, "%.2f deg (h)", spec.angleHorizontalDeg))
				: "default";

		String msg = String.format(Locale.ROOT,
				"[POV-Ray OBJ Import] Camera -> type=%s, cyl=%d, location=<%.3f, %.3f, %.3f>, "
						+ "look_at=%s, direction=<%.3f, %.3f, %.3f>, right=<%.3f, %.3f, %.3f> (aspect=%s), "
						+ "up=<%.3f, %.3f, %.3f> (aspect=%s), sky=<%.3f, %.3f, %.3f>, angle=%s, matrix=%s",
				spec.type, spec.cylinderType, spec.location.x, spec.location.y, spec.location.z,
				spec.hasLookAt
						? String.format(Locale.ROOT, "<%.3f, %.3f, %.3f>", spec.lookAt.x, spec.lookAt.y, spec.lookAt.z)
						: "none",
				spec.direction.x, spec.direction.y, spec.direction.z, spec.right.x, spec.right.y, spec.right.z,
				spec.rightUsesAspectRatio, spec.up.x, spec.up.y, spec.up.z, spec.upUsesAspectRatio, spec.sky.x,
				spec.sky.y, spec.sky.z, angleInfo, spec.matrix12 != null ? "yes" : "no");
		Log.log(Log.MESSAGE, PovrayCameraParser.class, msg);
	}

	public static CameraSpec parseCameraFromScene(String sceneText) {
		if (sceneText == null || sceneText.isEmpty()) {
			CameraSpec def = CameraSpec.defaultCamera();
			logCameraInfo(def);
			return def;
		}

		String stripped = stripComments(sceneText);
		Map<String, String> declaredCameras = extractDeclaredCameraBlocks(stripped);
		String activeBlock = extractActiveCameraBlock(stripped);
		if (activeBlock == null) {
			CameraSpec def = CameraSpec.defaultCamera();
			logCameraInfo(def);
			return def;
		}

		ParsedCameraFields combined = new ParsedCameraFields();

		String referencedName = findReferencedCameraIdentifier(activeBlock, declaredCameras);
		if (referencedName != null) {
			applyBlockToFields(declaredCameras.get(referencedName), combined);
		}

		applyBlockToFields(activeBlock, combined);

		Vec3 location = combined.location;
		Vec3 right = combined.right;
		Vec3 up = combined.up;
		Vec3 direction = combined.direction;
		Vec3 sky = combined.sky;
		Vec3 lookAt = combined.lookAt;
		boolean hasLookAt = combined.hasLookAt;

		for (TransformOp op : combined.transforms) {
			if ("translate".equals(op.kind)) {
				location = location.add(op.vec);
			} else if ("scale".equals(op.kind)) {
				location = location.mul(op.vec);
				right = right.mul(op.vec);
				up = up.mul(op.vec);
				direction = direction.mul(op.vec);
			} else if ("rotate".equals(op.kind)) {
				location = rotateDeg(location, op.vec);
				right = rotateDeg(right, op.vec);
				up = rotateDeg(up, op.vec);
				direction = rotateDeg(direction, op.vec);
				sky = rotateDeg(sky, op.vec);
				if (hasLookAt) {
					lookAt = rotateDeg(lookAt, op.vec);
				}
			}
		}

		CameraSpec resolved = new CameraSpec(combined.type, location, right, up, direction, sky, lookAt, hasLookAt,
				combined.rightUsesAspectRatio, combined.upUsesAspectRatio, combined.angleH, combined.angleV,
				combined.cylinderType, combined.matrix12);
		logCameraInfo(resolved);
		return resolved;
	}

	private static void applyBlockToFields(String block, ParsedCameraFields out) {
		if (block == null || block.isEmpty()) {
			return;
		}

		String lower = block.toLowerCase(Locale.ROOT);
		if (lower.contains("orthographic")) {
			out.type = CameraType.ORTHOGRAPHIC;
			out.hasType = true;
		} else if (lower.contains("ultra_wide_angle")) {
			out.type = CameraType.ULTRA_WIDE_ANGLE;
			out.hasType = true;
		} else if (lower.contains("fisheye")) {
			out.type = CameraType.FISHEYE;
			out.hasType = true;
		} else if (lower.contains("omnimax")) {
			out.type = CameraType.OMNIMAX;
			out.hasType = true;
		} else if (lower.contains("panoramic")) {
			out.type = CameraType.PANORAMIC;
			out.hasType = true;
		} else if (lower.contains("cylinder")) {
			out.type = CameraType.CYLINDER;
			out.hasType = true;
			Matcher cylMatcher = Pattern.compile("\\bcylinder\\s+(-?\\d+)")
				.matcher(lower);
			if (cylMatcher.find()) {
				out.cylinderType = parseIntSafe(cylMatcher.group(1), 1);
			}
		} else if (lower.contains("spherical")) {
			out.type = CameraType.SPHERICAL;
			out.hasType = true;
		} else if (!out.hasType && lower.contains("perspective")) {
			out.type = CameraType.PERSPECTIVE;
			out.hasType = true;
		}

		Vec3 parsedLoc = extractVec3Keyword(block, "location");
		if (parsedLoc != null) {
			out.location = parsedLoc;
		}

		if (hasImageAspectExpression(block, "right")) {
			out.rightUsesAspectRatio = true;
		} else {
			Vec3 parsedRight = extractVec3Keyword(block, "right");
			if (parsedRight != null) {
				out.right = parsedRight;
				out.rightUsesAspectRatio = false;
			}
		}

		if (hasImageAspectExpression(block, "up")) {
			out.upUsesAspectRatio = true;
		} else {
			Vec3 parsedUp = extractVec3Keyword(block, "up");
			if (parsedUp != null) {
				out.up = parsedUp;
				out.upUsesAspectRatio = false;
			}
		}

		Vec3 parsedDir = extractVec3Keyword(block, "direction");
		if (parsedDir != null) {
			out.direction = parsedDir;
		}
		Vec3 parsedSky = extractVec3Keyword(block, "sky");
		if (parsedSky != null) {
			out.sky = parsedSky;
		}
		Vec3 parsedLookAt = extractVec3Keyword(block, "look_at");
		if (parsedLookAt != null) {
			out.lookAt = parsedLookAt;
			out.hasLookAt = true;
		}

		Matcher angleMatcher = Pattern.compile(
				"\\bangle\\s+([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)(?:\\s+([-+]?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?))?",
				Pattern.CASE_INSENSITIVE)
			.matcher(block);
		if (angleMatcher.find()) {
			out.angleH = parseDoubleSafe(angleMatcher.group(1), 45.0);
			if (angleMatcher.group(2) != null) {
				out.angleV = parseDoubleSafe(angleMatcher.group(2), out.angleH);
			}
		}

		double[] parsedMatrix = extractMatrix12(block);
		if (parsedMatrix != null) {
			out.matrix12 = parsedMatrix;
		}

		out.transforms.addAll(extractTransforms(block));
	}

	private static boolean hasImageAspectExpression(String block, String keyword) {
		Matcher m = Pattern.compile("\\b" + Pattern.quote(keyword) + "\\b([^;{}]*)", Pattern.CASE_INSENSITIVE)
			.matcher(block);
		while (m.find()) {
			String tail = m.group(1)
				.toLowerCase(Locale.ROOT);
			if (tail.contains("image_width") || tail.contains("image_height")) {
				return true;
			}
		}
		return false;
	}

	private static Map<String, String> extractDeclaredCameraBlocks(String text) {
		Map<String, String> map = new LinkedHashMap<String, String>();
		Matcher m = Pattern
			.compile("#(?:declare|local)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*camera\\s*\\{", Pattern.CASE_INSENSITIVE)
			.matcher(text);
		while (m.find()) {
			String name = m.group(1);
			int braceStart = m.end() - 1;
			String body = extractBalancedBraceContent(text, braceStart);
			if (body != null) {
				map.put(name, body);
			}
		}
		return map;
	}

	private static String extractActiveCameraBlock(String text) {
		Matcher m = Pattern.compile("\\bcamera\\s*\\{", Pattern.CASE_INSENSITIVE)
			.matcher(text);
		String lastActiveBody = null;
		while (m.find()) {
			int matchStart = m.start();
			if (isPrecededByDeclarationEquals(text, matchStart)) {
				continue;
			}
			int braceStart = m.end() - 1;
			String body = extractBalancedBraceContent(text, braceStart);
			if (body != null) {
				lastActiveBody = body;
			}
		}
		return lastActiveBody;
	}

	private static boolean isPrecededByDeclarationEquals(String text, int cameraKeywordStart) {
		int i = cameraKeywordStart - 1;
		while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
			i--;
		}
		if (i < 0 || text.charAt(i) != '=') {
			return false;
		}
		i--;
		while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
			i--;
		}
		int identEnd = i + 1;
		while (i >= 0 && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) {
			i--;
		}
		if (identEnd <= i + 1) {
			return false;
		}
		while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
			i--;
		}
		int kwEnd = i + 1;
		while (i >= 0 && (Character.isLetter(text.charAt(i)) || text.charAt(i) == '#')) {
			i--;
		}
		String kw = text.substring(i + 1, kwEnd)
			.toLowerCase(Locale.ROOT);
		return "#declare".equals(kw) || "#local".equals(kw);
	}

	private static String findReferencedCameraIdentifier(String activeBlock, Map<String, String> declaredCameras) {
		Matcher wordMatcher = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\b")
			.matcher(activeBlock);
		while (wordMatcher.find()) {
			String candidate = wordMatcher.group(1);
			if (declaredCameras.containsKey(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	private static String extractBalancedBraceContent(String text, int braceStart) {
		if (braceStart < 0 || braceStart >= text.length() || text.charAt(braceStart) != '{') {
			return null;
		}
		int depth = 0;
		for (int i = braceStart; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '{') {
				depth++;
			} else if (c == '}') {
				depth--;
				if (depth == 0) {
					return text.substring(braceStart + 1, i);
				}
			}
		}
		return null;
	}

	private static final class TransformOp {
		final String kind;
		final Vec3 vec;

		TransformOp(String kind, Vec3 vec) {
			this.kind = kind;
			this.vec = vec;
		}
	}

	private static List<TransformOp> extractTransforms(String block) {
		List<TransformOp> list = new ArrayList<TransformOp>();
		Matcher m = Pattern.compile("\\b(translate|rotate|scale)\\s*<\\s*([^>]+?)\\s*>", Pattern.CASE_INSENSITIVE)
			.matcher(block);
		while (m.find()) {
			String kind = m.group(1)
				.toLowerCase(Locale.ROOT);
			Vec3 v = parseVec3Components(m.group(2));
			if (v != null) {
				list.add(new TransformOp(kind, v));
			}
		}
		return list;
	}

	private static double[] extractMatrix12(String block) {
		Matcher m = Pattern.compile("\\bmatrix\\s*<\\s*([^>]+?)\\s*>", Pattern.CASE_INSENSITIVE)
			.matcher(block);
		if (!m.find()) {
			return null;
		}
		String[] parts = m.group(1)
			.split(",");
		if (parts.length < 12) {
			return null;
		}
		double[] res = new double[12];
		for (int i = 0; i < 12; i++) {
			res[i] = parseDoubleSafe(parts[i].trim(), i == 0 || i == 4 || i == 8 ? 1.0 : 0.0);
		}
		return res;
	}

	private static Vec3 extractVec3Keyword(String block, String keyword) {
		Matcher m = Pattern.compile("\\b" + Pattern.quote(keyword) + "\\s*<\\s*([^>]+?)\\s*>", Pattern.CASE_INSENSITIVE)
			.matcher(block);
		if (!m.find()) {
			return null;
		}
		return parseVec3Components(m.group(1));
	}

	private static Vec3 parseVec3Components(String raw) {
		if (raw == null) {
			return null;
		}
		String[] parts = raw.split(",");
		if (parts.length != 3) {
			return null;
		}
		double x = parseDoubleSafe(parts[0].trim(), 0.0);
		double y = parseDoubleSafe(parts[1].trim(), 0.0);
		double z = parseDoubleSafe(parts[2].trim(), 0.0);
		return new Vec3(x, y, z);
	}

	private static Vec3 rotateDeg(Vec3 v, Vec3 deg) {
		double rx = Math.toRadians(deg.x);
		double ry = Math.toRadians(deg.y);
		double rz = Math.toRadians(deg.z);

		// Rotation X
		double cx = Math.cos(rx), sx = Math.sin(rx);
		double y1 = v.y * cx - v.z * sx;
		double z1 = v.y * sx + v.z * cx;
		double x1 = v.x;

		// Rotation Y
		double cy = Math.cos(ry), sy = Math.sin(ry);
		double x2 = x1 * cy + z1 * sy;
		double z2 = -x1 * sy + z1 * cy;
		double y2 = y1;

		// Rotation Z
		double cz = Math.cos(rz), sz = Math.sin(rz);
		double x3 = x2 * cz - y2 * sz;
		double y3 = x2 * sz + y2 * cz;

		return new Vec3(x3, y3, z2);
	}

	private static String stripComments(String src) {
		String noBlock = src.replaceAll("/\\*[\\s\\S]*?\\*/", " ");
		return noBlock.replaceAll("//[^\\n]*", " ");
	}

	private static double parseDoubleSafe(String s, double fallback) {
		try {
			return Double.parseDouble(s);
		} catch (Exception ex) {
			return fallback;
		}
	}

	private static int parseIntSafe(String s, int fallback) {
		try {
			return Integer.parseInt(s.trim());
		} catch (Exception ex) {
			return fallback;
		}
	}
}