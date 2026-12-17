package org.rodoco.jedit.plugins.povray.converter;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.rodoco.jedit.plugins.povray.converter.PovrayCameraParser.Vec3;

public final class ObjToPovConverter {

	public static final class MaterialDef {
		public final String name;
		public final double r;
		public final double g;
		public final double b;
		public final double transmit;
		public final String mapKd;
		public final double ns;
		public final double ksR;
		public final double ksG;
		public final double ksB;
		public final double keR;
		public final double keG;
		public final double keB;

		public MaterialDef(String name, double r, double g, double b, double transmit, String mapKd, double ns,
				double ksR, double ksG, double ksB, double keR, double keG, double keB) {
			this.name = name;
			this.r = r;
			this.g = g;
			this.b = b;
			this.transmit = transmit;
			this.mapKd = mapKd;
			this.ns = ns;
			this.ksR = ksR;
			this.ksG = ksG;
			this.ksB = ksB;
			this.keR = keR;
			this.keG = keG;
			this.keB = keB;
		}
	}

	public static final class FaceTri {
		public final int v0, v1, v2;
		public final int n0, n1, n2; // -1 si absent
		public final int t0, t1, t2; // -1 si absent
		public final int materialIndex;

		public FaceTri(int v0, int v1, int v2, int n0, int n1, int n2, int t0, int t1, int t2, int materialIndex) {
			this.v0 = v0;
			this.v1 = v1;
			this.v2 = v2;
			this.n0 = n0;
			this.n1 = n1;
			this.n2 = n2;
			this.t0 = t0;
			this.t1 = t1;
			this.t2 = t2;
			this.materialIndex = materialIndex;
		}
	}

	public static final class SubMesh {
		public final String rawGroupName;
		public final String identifier;
		public final List<Vec3> vertices;
		public final List<Vec3> normals;
		public final List<double[]> uvs; // [u, v]
		public final List<FaceTri> triangles;

		public SubMesh(String rawGroupName, String identifier, List<Vec3> vertices, List<Vec3> normals,
				List<double[]> uvs, List<FaceTri> triangles) {
			this.rawGroupName = rawGroupName;
			this.identifier = identifier;
			this.vertices = vertices;
			this.normals = normals;
			this.uvs = uvs;
			this.triangles = triangles;
		}
	}

	public static final class MeshData {
		public final String objectIdentifier;
		public final List<Vec3> vertices;
		public final List<Vec3> normals;
		public final List<double[]> uvs; // [u, v]
		public final List<MaterialDef> materials;
		public final List<FaceTri> triangles;
		public final List<SubMesh> subMeshes;

		public MeshData(String objectIdentifier, List<Vec3> vertices, List<Vec3> normals, List<double[]> uvs,
				List<MaterialDef> materials, List<FaceTri> triangles) {
			this(objectIdentifier, vertices, normals, uvs, materials, triangles, null);
		}

		public MeshData(String objectIdentifier, List<Vec3> vertices, List<Vec3> normals, List<double[]> uvs,
				List<MaterialDef> materials, List<FaceTri> triangles, List<SubMesh> subMeshes) {
			this.objectIdentifier = objectIdentifier;
			this.vertices = vertices;
			this.normals = normals;
			this.uvs = uvs;
			this.materials = materials;
			this.triangles = triangles;
			this.subMeshes = (subMeshes != null) ? subMeshes : new ArrayList<SubMesh>();
		}
	}

	private static final class RawGroupBuilder {
		final String rawName;
		final List<FaceTri> rawTriangles = new ArrayList<FaceTri>();

		RawGroupBuilder(String rawName) {
			this.rawName = rawName;
		}
	}

	private ObjToPovConverter() {
	}

	public static MeshData parseObjFile(File objFile) throws IOException {
		List<Vec3> vertices = new ArrayList<Vec3>();
		List<Vec3> normals = new ArrayList<Vec3>();
		List<double[]> uvs = new ArrayList<double[]>();
		List<FaceTri> allTriangles = new ArrayList<FaceTri>();

		Map<String, Integer> matNameToIndex = new LinkedHashMap<String, Integer>();
		List<MaterialDef> materials = new ArrayList<MaterialDef>();

		// Matériau par défaut (index 0)
		matNameToIndex.put("__default__", 0);
		materials.add(new MaterialDef("__default__", 0.75, 0.75, 0.75, 0.0, null, 20.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
		int currentMatIdx = 0;

		String firstObjectOrGroupName = null;
		String currentGroupName = null;
		List<RawGroupBuilder> groupBuilders = new ArrayList<RawGroupBuilder>();
		RawGroupBuilder currentGroup = null;

		File parentDir = objFile.getParentFile();

		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(new FileInputStream(objFile), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				int commentIdx = line.indexOf('#');
				if (commentIdx >= 0) {
					line = line.substring(0, commentIdx);
				}
				String trimmed = line.trim();
				if (trimmed.isEmpty()) {
					continue;
				}

				String[] parts = trimmed.split("\\s+");
				String head = parts[0];

				if (("o".equals(head) || "g".equals(head)) && parts.length >= 2) {
					String groupLabel = trimmed.substring(head.length()).trim();
					if (!groupLabel.isEmpty()) {
						if (firstObjectOrGroupName == null) {
							firstObjectOrGroupName = groupLabel;
						}
						currentGroupName = groupLabel;
						currentGroup = null; // Sera créé dès qu'une face 'f' arrive dans ce groupe
					}
				} else if ("mtllib".equalsIgnoreCase(head) && parts.length >= 2) {
					String mtlRel = trimmed.substring(head.length()).trim();
					File mtlFile = new File(mtlRel);
					if (!mtlFile.isAbsolute() && parentDir != null) {
						mtlFile = new File(parentDir, mtlRel);
					}
					if (mtlFile.isFile()) {
						loadMtlFile(mtlFile, matNameToIndex, materials);
					}
				} else if ("usemtl".equalsIgnoreCase(head) && parts.length >= 2) {
					String matName = trimmed.substring(head.length()).trim();
					Integer idx = matNameToIndex.get(matName);
					if (idx == null) {
						idx = materials.size();
						matNameToIndex.put(matName, idx);
						materials.add(new MaterialDef(matName, 0.75, 0.75, 0.75, 0.0, null, 20.0, 0.0, 0.0, 0.0, 0.0,
								0.0, 0.0));
					}
					currentMatIdx = idx;
				} else if ("v".equals(head) && parts.length >= 4) {
					double x = parseDouble(parts[1], 0.0);
					double y = parseDouble(parts[2], 0.0);
					double z = parseDouble(parts[3], 0.0);
					vertices.add(new Vec3(x, y, z));
				} else if ("vn".equals(head) && parts.length >= 4) {
					double nx = parseDouble(parts[1], 0.0);
					double ny = parseDouble(parts[2], 1.0);
					double nz = parseDouble(parts[3], 0.0);
					normals.add(new Vec3(nx, ny, nz).normalize());
				} else if ("vt".equals(head) && parts.length >= 3) {
					double u = parseDouble(parts[1], 0.0);
					double v = parseDouble(parts[2], 0.0);
					uvs.add(new double[] { u, v });
				} else if ("f".equals(head) && parts.length >= 4) {
					if (currentGroup == null) {
						String effectiveGroup = (currentGroupName != null && !currentGroupName.isEmpty())
								? currentGroupName
								: "Part";
						currentGroup = new RawGroupBuilder(effectiveGroup);
						groupBuilders.add(currentGroup);
					}

					List<int[]> poly = new ArrayList<int[]>(parts.length - 1);
					for (int i = 1; i < parts.length; i++) {
						int[] corner = parseFaceCorner(parts[i], vertices.size(), uvs.size(), normals.size());
						if (corner != null && corner[0] >= 0) {
							poly.add(corner);
						}
					}
					for (int i = 1; i + 1 < poly.size(); i++) {
						int[] c0 = poly.get(0);
						int[] c1 = poly.get(i);
						int[] c2 = poly.get(i + 1);
						FaceTri tri = new FaceTri(c0[0], c1[0], c2[0], c0[2], c1[2], c2[2], c0[1], c1[1], c2[1],
								currentMatIdx);
						allTriangles.add(tri);
						currentGroup.rawTriangles.add(tri);
					}
				}
			}
		}

		String rawObjectName = firstObjectOrGroupName;
		if (rawObjectName == null || rawObjectName.isEmpty()) {
			String fileName = objFile.getName();
			int dot = fileName.lastIndexOf('.');
			rawObjectName = (dot > 0) ? fileName.substring(0, dot) : fileName;
		}
		String rootIdent = sanitizePovIdentifier(rawObjectName);

		List<SubMesh> subMeshes = buildSubMeshes(rootIdent, groupBuilders, vertices, normals, uvs);

		return new MeshData(rootIdent, vertices, normals, uvs, materials, allTriangles, subMeshes);
	}

	private static List<SubMesh> buildSubMeshes(String rootIdent, List<RawGroupBuilder> groupBuilders,
			List<Vec3> globalVertices, List<Vec3> globalNormals, List<double[]> globalUvs) {
		List<SubMesh> result = new ArrayList<SubMesh>(groupBuilders.size());
		Set<String> usedIdentifiers = new HashSet<String>();
		usedIdentifiers.add(rootIdent);

		for (int gIdx = 0; gIdx < groupBuilders.size(); gIdx++) {
			RawGroupBuilder rawGroup = groupBuilders.get(gIdx);
			if (rawGroup.rawTriangles.isEmpty()) {
				continue;
			}

			String basePartIdent = sanitizePovIdentifier(rawGroup.rawName);
			String candidate = rootIdent + "_" + basePartIdent;
			if (!usedIdentifiers.add(candidate)) {
				int suffix = 2;
				while (!usedIdentifiers.add(candidate + "_" + suffix)) {
					suffix++;
				}
				candidate = candidate + "_" + suffix;
			}

			Map<Integer, Integer> vRemap = new HashMap<Integer, Integer>();
			Map<Integer, Integer> nRemap = new HashMap<Integer, Integer>();
			Map<Integer, Integer> tRemap = new HashMap<Integer, Integer>();

			List<Vec3> localVertices = new ArrayList<Vec3>();
			List<Vec3> localNormals = new ArrayList<Vec3>();
			List<double[]> localUvs = new ArrayList<double[]>();
			List<FaceTri> localTriangles = new ArrayList<FaceTri>(rawGroup.rawTriangles.size());

			for (FaceTri tri : rawGroup.rawTriangles) {
				int lv0 = remapIndex(tri.v0, vRemap, globalVertices, localVertices);
				int lv1 = remapIndex(tri.v1, vRemap, globalVertices, localVertices);
				int lv2 = remapIndex(tri.v2, vRemap, globalVertices, localVertices);

				int ln0 = remapIndex(tri.n0, nRemap, globalNormals, localNormals);
				int ln1 = remapIndex(tri.n1, nRemap, globalNormals, localNormals);
				int ln2 = remapIndex(tri.n2, nRemap, globalNormals, localNormals);

				int lt0 = remapIndex(tri.t0, tRemap, globalUvs, localUvs);
				int lt1 = remapIndex(tri.t1, tRemap, globalUvs, localUvs);
				int lt2 = remapIndex(tri.t2, tRemap, globalUvs, localUvs);

				localTriangles.add(new FaceTri(lv0, lv1, lv2, ln0, ln1, ln2, lt0, lt1, lt2, tri.materialIndex));
			}

			result.add(new SubMesh(rawGroup.rawName, candidate, localVertices, localNormals, localUvs, localTriangles));
		}

		return result;
	}

	private static <T> int remapIndex(int globalIdx, Map<Integer, Integer> remap, List<T> globalList,
			List<T> localList) {
		if (globalIdx < 0 || globalIdx >= globalList.size()) {
			return -1;
		}
		Integer existing = remap.get(globalIdx);
		if (existing != null) {
			return existing;
		}
		int localIdx = localList.size();
		localList.add(globalList.get(globalIdx));
		remap.put(globalIdx, localIdx);
		return localIdx;
	}

	private static void loadMtlFile(File mtlFile, Map<String, Integer> matNameToIndex, List<MaterialDef> materials) {
		String currentName = null;
		double r = 0.75, g = 0.75, b = 0.75;
		double transmit = 0.0;
		String mapKd = null;
		double ns = 20.0;
		double ksR = 0.0, ksG = 0.0, ksB = 0.0;
		double keR = 0.0, keG = 0.0, keB = 0.0;

		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(new FileInputStream(mtlFile), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				int commentIdx = line.indexOf('#');
				if (commentIdx >= 0) {
					line = line.substring(0, commentIdx);
				}
				String trimmed = line.trim();
				if (trimmed.isEmpty()) {
					continue;
				}
				String[] parts = trimmed.split("\\s+");
				String head = parts[0];

				if ("newmtl".equalsIgnoreCase(head) && parts.length >= 2) {
					if (currentName != null) {
						storeMaterial(matNameToIndex, materials, currentName, r, g, b, transmit, mapKd, ns, ksR, ksG,
								ksB, keR, keG, keB);
					}
					currentName = trimmed.substring(head.length()).trim();
					r = 0.75;
					g = 0.75;
					b = 0.75;
					transmit = 0.0;
					mapKd = null;
					ns = 20.0;
					ksR = 0.0;
					ksG = 0.0;
					ksB = 0.0;
					keR = 0.0;
					keG = 0.0;
					keB = 0.0;
				} else if ("Kd".equalsIgnoreCase(head) && parts.length >= 4) {
					r = clamp01(parseDouble(parts[1], 0.75));
					g = clamp01(parseDouble(parts[2], 0.75));
					b = clamp01(parseDouble(parts[3], 0.75));
				} else if ("Ns".equalsIgnoreCase(head) && parts.length >= 2) {
					ns = Math.max(0.0, parseDouble(parts[1], 20.0));
				} else if ("Ks".equalsIgnoreCase(head) && parts.length >= 4) {
					ksR = clamp01(parseDouble(parts[1], 0.0));
					ksG = clamp01(parseDouble(parts[2], 0.0));
					ksB = clamp01(parseDouble(parts[3], 0.0));
				} else if ("Ke".equalsIgnoreCase(head) && parts.length >= 4) {
					keR = clamp01(parseDouble(parts[1], 0.0));
					keG = clamp01(parseDouble(parts[2], 0.0));
					keB = clamp01(parseDouble(parts[3], 0.0));
				} else if ("d".equalsIgnoreCase(head) && parts.length >= 2) {
					double dissolve = clamp01(parseDouble(parts[1], 1.0));
					transmit = clamp01(1.0 - dissolve);
				} else if ("Tr".equalsIgnoreCase(head) && parts.length >= 2) {
					transmit = clamp01(parseDouble(parts[1], 0.0));
				} else if ("map_Kd".equalsIgnoreCase(head) && parts.length >= 2) {
					mapKd = trimmed.substring(head.length()).trim();
				}
			}
			if (currentName != null) {
				storeMaterial(matNameToIndex, materials, currentName, r, g, b, transmit, mapKd, ns, ksR, ksG, ksB, keR,
						keG, keB);
			}
		} catch (IOException ignored) {
			// On garde les matériaux déjà chargés ou le défaut
		}
	}

	private static void storeMaterial(Map<String, Integer> matNameToIndex, List<MaterialDef> materials, String name,
			double r, double g, double b, double transmit, String mapKd, double ns, double ksR, double ksG, double ksB,
			double keR, double keG, double keB) {
		MaterialDef def = new MaterialDef(name, r, g, b, transmit, mapKd, ns, ksR, ksG, ksB, keR, keG, keB);
		Integer existing = matNameToIndex.get(name);
		if (existing == null) {
			int idx = materials.size();
			matNameToIndex.put(name, idx);
			materials.add(def);
		} else {
			materials.set(existing, def);
		}
	}

	private static int[] parseFaceCorner(String token, int vCount, int vtCount, int vnCount) {
		String[] split = token.split("/", -1);
		int vIdx = resolveIndex(split[0], vCount);
		if (vIdx < 0) {
			return null;
		}
		int vtIdx = (split.length >= 2 && !split[1].isEmpty()) ? resolveIndex(split[1], vtCount) : -1;
		int vnIdx = (split.length >= 3 && !split[2].isEmpty()) ? resolveIndex(split[2], vnCount) : -1;
		return new int[] { vIdx, vtIdx, vnIdx };
	}

	private static int resolveIndex(String rawIdx, int size) {
		try {
			int val = Integer.parseInt(rawIdx.trim());
			if (val > 0) {
				int zeroBased = val - 1;
				return (zeroBased >= 0 && zeroBased < size) ? zeroBased : -1;
			} else if (val < 0) {
				int zeroBased = size + val;
				return (zeroBased >= 0 && zeroBased < size) ? zeroBased : -1;
			}
			return -1;
		} catch (NumberFormatException ex) {
			return -1;
		}
	}

	public static String sanitizePovIdentifier(String raw) {
		if (raw == null || raw.isEmpty()) {
			return "ImportedObj";
		}
		StringBuilder sb = new StringBuilder(raw.length() + 4);
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') {
				sb.append(c);
			} else {
				sb.append('_');
			}
		}
		if (sb.length() == 0) {
			return "ImportedObj";
		}
		char first = sb.charAt(0);
		if (!((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z') || first == '_')) {
			sb.insert(0, "Obj_");
		}
		return sb.toString();
	}

	public static String generatePovraySnippet(MeshData mesh, Vec3 translateVec, Vec3 rotateVec, Vec3 scaleVec) {
		StringBuilder sb = new StringBuilder();
		String rootName = mesh.objectIdentifier;

		List<SubMesh> effectiveSubMeshes = mesh.subMeshes;
		if (effectiveSubMeshes == null || effectiveSubMeshes.isEmpty()) {
			SubMesh fallback = new SubMesh(rootName, rootName + "_Part", mesh.vertices, mesh.normals, mesh.uvs,
					mesh.triangles);
			effectiveSubMeshes = new ArrayList<SubMesh>(1);
			effectiveSubMeshes.add(fallback);
		}

		for (SubMesh part : effectiveSubMeshes) {
			if (part.triangles.isEmpty() || part.vertices.isEmpty()) {
				continue;
			}
			appendSubMeshDeclaration(sb, part, mesh.materials);
		}

		sb.append("#declare ").append(rootName).append(" = union {\n");
		for (SubMesh part : effectiveSubMeshes) {
			if (part.triangles.isEmpty() || part.vertices.isEmpty()) {
				continue;
			}
			sb.append("\tobject { ").append(part.identifier).append(" } // ")
					.append(escapePovComment(part.rawGroupName)).append("\n");
		}
		sb.append("}\n\n");

		// Instanciation unique dans l'ordre Scale -> Rotate -> Translate
		sb.append("object {\n");
		sb.append("\t").append(rootName).append("\n");
		sb.append("\tscale <").append(fmt(scaleVec.x)).append(", ").append(fmt(scaleVec.y)).append(", ")
				.append(fmt(scaleVec.z)).append(">\n");
		sb.append("\trotate <").append(fmt(rotateVec.x)).append(", ").append(fmt(rotateVec.y)).append(", ")
				.append(fmt(rotateVec.z)).append(">\n");
		sb.append("\ttranslate <").append(fmt(translateVec.x)).append(", ").append(fmt(translateVec.y)).append(", ")
				.append(fmt(translateVec.z)).append(">\n");
		sb.append("}\n");

		return sb.toString();
	}

	private static void appendSubMeshDeclaration(StringBuilder sb, SubMesh part, List<MaterialDef> materials) {
		boolean hasAnyFaceNormals = !part.normals.isEmpty();
		if (hasAnyFaceNormals) {
			for (FaceTri t : part.triangles) {
				if (t.n0 < 0 || t.n1 < 0 || t.n2 < 0) {
					hasAnyFaceNormals = false;
					break;
				}
			}
		}

		boolean hasAnyFaceUvs = !part.uvs.isEmpty();
		if (hasAnyFaceUvs) {
			for (FaceTri t : part.triangles) {
				if (t.t0 < 0 || t.t1 < 0 || t.t2 < 0) {
					hasAnyFaceUvs = false;
					break;
				}
			}
		}

		sb.append("// Groupe OBJ : ").append(escapePovComment(part.rawGroupName)).append("\n");
		sb.append("#declare ").append(part.identifier).append(" = mesh2 {\n");

		// vertex_vectors
		sb.append("\tvertex_vectors {\n");
		sb.append("\t\t").append(part.vertices.size());
		for (Vec3 v : part.vertices) {
			sb.append(",\n\t\t<").append(fmt(v.x)).append(", ").append(fmt(v.y)).append(", ").append(fmt(v.z))
					.append(">");
		}
		sb.append("\n\t}\n");

		// normal_vectors (si présentes sur toutes les facettes du sous-maillage)
		if (hasAnyFaceNormals) {
			sb.append("\tnormal_vectors {\n");
			sb.append("\t\t").append(part.normals.size());
			for (Vec3 n : part.normals) {
				sb.append(",\n\t\t<").append(fmt(n.x)).append(", ").append(fmt(n.y)).append(", ").append(fmt(n.z))
						.append(">");
			}
			sb.append("\n\t}\n");
		}

		// uv_vectors (si présentes sur toutes les facettes du sous-maillage)
		if (hasAnyFaceUvs) {
			sb.append("\tuv_vectors {\n");
			sb.append("\t\t").append(part.uvs.size());
			for (double[] uv : part.uvs) {
				sb.append(",\n\t\t<").append(fmt(uv[0])).append(", ").append(fmt(uv[1])).append(">");
			}
			sb.append("\n\t}\n");
		}

		// texture_list
		sb.append("\ttexture_list {\n");
		sb.append("\t\t").append(materials.size());
		for (MaterialDef mat : materials) {
			appendMaterialTexture(sb, mat, hasAnyFaceUvs);
		}
		sb.append("\n\t}\n");

		// face_indices
		sb.append("\tface_indices {\n");
		sb.append("\t\t").append(part.triangles.size());
		for (FaceTri t : part.triangles) {
			sb.append(",\n\t\t<").append(t.v0).append(", ").append(t.v1).append(", ").append(t.v2).append(">, ")
					.append(t.materialIndex);
		}
		sb.append("\n\t}\n");

		if (hasAnyFaceNormals) {
			sb.append("\tnormal_indices {\n");
			sb.append("\t\t").append(part.triangles.size());
			for (FaceTri t : part.triangles) {
				sb.append(",\n\t\t<").append(t.n0).append(", ").append(t.n1).append(", ").append(t.n2).append(">");
			}
			sb.append("\n\t}\n");
		}

		if (hasAnyFaceUvs) {
			sb.append("\tuv_indices {\n");
			sb.append("\t\t").append(part.triangles.size());
			for (FaceTri t : part.triangles) {
				sb.append(",\n\t\t<").append(t.t0).append(", ").append(t.t1).append(", ").append(t.t2).append(">");
			}
			sb.append("\n\t}\n");
		}

		sb.append("}\n\n");
	}

	private static void appendMaterialTexture(StringBuilder sb, MaterialDef mat, boolean hasAnyFaceUvs) {
		sb.append(",\n\t\ttexture {\n");

		boolean hasImageMap = hasAnyFaceUvs && mat.mapKd != null && !mat.mapKd.isEmpty();
		if (hasImageMap) {
			String escapedPath = mat.mapKd.replace("\\", "/").replace("\"", "\\\"");
			String povImgType = detectPovImageType(escapedPath);
			sb.append("\t\t\tpigment {\n");
			sb.append("\t\t\t\tuv_mapping\n");
			sb.append("\t\t\t\timage_map { ").append(povImgType).append(" \"").append(escapedPath).append("\"");
			if (mat.transmit > 1e-6) {
				sb.append(" transmit all ").append(fmt(mat.transmit));
			}
			sb.append(" }\n");
			sb.append("\t\t\t}\n");
		} else if (mat.transmit > 1e-6) {
			sb.append("\t\t\tpigment { color rgbt <").append(fmt(mat.r)).append(", ").append(fmt(mat.g)).append(", ")
					.append(fmt(mat.b)).append(", ").append(fmt(mat.transmit)).append("> }\n");
		} else {
			sb.append("\t\t\tpigment { color rgb <").append(fmt(mat.r)).append(", ").append(fmt(mat.g)).append(", ")
					.append(fmt(mat.b)).append("> }\n");
		}

		double kdMax = Math.max(mat.r, Math.max(mat.g, mat.b));
		double kdLuma = 0.2126 * mat.r + 0.7152 * mat.g + 0.0722 * mat.b;
		double diffuseVal;
		if (hasImageMap) {
			diffuseVal = 0.85 * (1.0 - mat.transmit);
		} else if (kdMax <= 1e-6) {
			diffuseVal = 0.0;
		} else {
			double rawDiffuse = 0.65 * kdLuma + 0.35 * kdMax;
			diffuseVal = clamp01((0.15 + 0.70 * rawDiffuse) * (1.0 - mat.transmit));
		}

		double specLevel = Math.max(mat.ksR, Math.max(mat.ksG, mat.ksB));
		double baseRoughness = 1.0 / Math.sqrt(Math.max(mat.ns, 1.0));
		double specFactor = (specLevel > 1e-4) ? (1.0 + 0.6 * (1.0 - Math.min(1.0, specLevel))) : 1.4;
		double roughness = Math.max(0.005, Math.min(0.45, baseRoughness * specFactor));
		double emissionLevel = Math.max(mat.keR, Math.max(mat.keG, mat.keB));

		sb.append("\t\t\tfinish {\n");
		sb.append("\t\t\t\tdiffuse ").append(fmt(diffuseVal)).append("\n");
		if (specLevel > 1e-4) {
			sb.append("\t\t\t\tspecular ").append(fmt(specLevel)).append("\n");
			sb.append("\t\t\t\troughness ").append(fmt(roughness)).append("\n");
			sb.append("\t\t\t\treflection {\n");
			sb.append("\t\t\t\t\tcolor rgb <").append(fmt(mat.ksR * 0.15)).append(", ").append(fmt(mat.ksG * 0.15))
					.append(", ").append(fmt(mat.ksB * 0.15)).append(">\n");
			sb.append("\t\t\t\t}\n");
		}
		if (emissionLevel > 1e-4) {
			sb.append("\t\t\t\temission rgb <").append(fmt(mat.keR)).append(", ").append(fmt(mat.keG)).append(", ")
					.append(fmt(mat.keB)).append(">\n");
		}
		sb.append("\t\t\t}\n");
		sb.append("\t\t}");
	}

	private static String escapePovComment(String raw) {
		if (raw == null) {
			return "";
		}
		return raw.replace("\r", " ").replace("\n", " ");
	}

	private static String detectPovImageType(String path) {
		String lower = path.toLowerCase(Locale.ROOT);
		if (lower.endsWith(".png")) {
			return "png";
		}
		if (lower.endsWith(".tif") || lower.endsWith(".tiff")) {
			return "tiff";
		}
		if (lower.endsWith(".tga")) {
			return "tga";
		}
		if (lower.endsWith(".bmp")) {
			return "bmp";
		}
		return "jpeg";
	}

	private static String fmt(double val) {
		if (Math.abs(val) < 1e-9) {
			val = 0.0;
		}
		return String.format(Locale.ROOT, "%.4f", val);
	}

	private static double clamp01(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}

	private static double parseDouble(String s, double fallback) {
		try {
			return Double.parseDouble(s.trim());
		} catch (Exception ex) {
			return fallback;
		}
	}
}