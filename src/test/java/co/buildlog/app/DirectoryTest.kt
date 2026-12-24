package co.buildlog.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Directorio del equipo: lectura de los CSV, archivo cifrado por persona y acceso por rol. */
class DirectoryTest {
    private val roles = "rol;componentes;plantilla\nResidente;OBRA|COMPRA|PMT;OBRA\nSST;sst;\nControl;TODOS;\n"
    private val proyectos = "proyecto;contrato;objeto;contratista;interventoria;entidad;ubicacion\n" +
        "VIA 1;C-1;Vía;Uno;Inter;Ent;Calle 1\nPARQUE 2;C-2;Parque;Dos;Inter;Ent;Barrio\n"
    private val personas = "cedula;nombre;cargo;rol;proyectos;empresa\n" +
        "1000000001;Ana Ejemplo;Residente de obra;Residente;VIA 1;Contratista\n" +
        "1000000002;Bruno Ejemplo;Profesional SST;SST;VIA 1|PARQUE 2;Interventoría\n" +
        "1000000003;Carla Ejemplo;Control;Control;TODOS;Entidad\n"
    private val key = Directory.teamKey("token-de-prueba-0123456789abcdef")
    private fun src(pe: String = personas, pr: String = proyectos, ro: String = roles) = Directory.read(pe, pr, ro)
    private fun file() = Directory.build(src(), key, now = 1234L)
    private fun errors(pe: String = personas, pr: String = proyectos, ro: String = roles) = src(pe, pr, ro).errors

    // ---------- CSV ----------

    @Test fun csv_puntoYComaYComa() {
        assertEquals(listOf("a", "b", "c"), Csv.parse("a;b;c\n1;2;3").first().cells)
        assertEquals(listOf("1", "2", "3"), Csv.parse("a,b,c\r\n1,2,3\r\n")[1].cells)
        // Con «;» de separador, las comas son texto.
        assertEquals(listOf("Calle 1, esquina", "x"), Csv.parse("a;b\nCalle 1, esquina;x")[1].cells)
    }

    @Test fun csv_comillas() {
        val r = Csv.parse("a;b\n\"uno; dos\";\"dijo \"\"hola\"\"\"\n\"dos\nlíneas\";fin\nultima;5\" de tubo")
        assertEquals(listOf("uno; dos", "dijo \"hola\""), r[1].cells)
        assertEquals(listOf("dos\nlíneas", "fin"), r[2].cells)
        assertEquals("5\" de tubo", r[3].cells[1])
    }

    @Test fun csv_bomLineasVaciasYNumeroDeLinea() {
        val r = Csv.parse("\uFEFFa;b\n\n1;2\n;\n\"x\ny\";3\n4;5\n")
        assertEquals("a", r[0].cells[0])
        assertEquals(listOf(1, 3, 5, 7), r.map { it.line }) // las vacías no cuentan como fila, pero sí como línea
        assertTrue(Csv.parse("").isEmpty())
        assertEquals(listOf("a", "b"), Csv.parse("sep=;\na;b\n1;2").first().cells) // línea que agrega Excel
    }

    @Test fun csv_utf8OWindows1252() {
        assertEquals("Peña", Csv.decode("Peña".toByteArray(Charsets.UTF_8)))
        assertEquals("Peña", Csv.decode("Peña".toByteArray(charset("windows-1252"))))
        val conBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "cédula;nombre".toByteArray()
        assertEquals("personas", Directory.kind(Csv.decode(conBom)))
    }

    // ---------- los tres archivos ----------

    @Test fun leer_sinErrores() {
        val s = src()
        assertEquals(emptyList<String>(), s.errors)
        assertEquals(3, s.people.size)
        assertEquals(listOf("VIA 1", "PARQUE 2"), s.people[1].projects)
        assertNull(s.people[2].projects)
        assertEquals(listOf("OBRA", "COMPRA", "PMT"), s.roles[0].components)
        assertEquals(listOf("SST"), s.roles[1].components) // la clave se acepta en minúsculas
        assertNull(s.roles[2].components)
        assertEquals("OBRA", s.roles[0].template)
    }

    @Test fun leer_conComasEncabezadosConTildeYNombresDeComponente() {
        val s = Directory.read(
            "Cédula,Nombre,Cargo,Rol,Proyectos,Empresa\n\"1.000.000.001\",Ana,Residente,residente,via 1,contratista\n",
            "Proyecto,Contrato,Objeto,Contratista,Interventoría,Entidad,Ubicación\nVIA 1,C-1,\"Vía, tramo 1\",Uno,Inter,Ent,Calle 1\n",
            "Rol,Componentes,Plantilla\nResidente,Obra|Compras|Tránsito|Lluvias,obra\n")
        assertEquals(emptyList<String>(), s.errors)
        assertEquals("1000000001", s.people[0].cedula)
        assertEquals("Contratista", s.people[0].empresa)
        assertEquals("Vía, tramo 1", s.projects[0].objeto)
        assertEquals("Inter", s.projects[0].interventoria)
        assertEquals(listOf("OBRA", "COMPRA", "PMT", "LLUVIA"), s.roles[0].components)
    }

    @Test fun leer_cualArchivoEs() {
        assertEquals("personas", Directory.kind(personas))
        assertEquals("proyectos", Directory.kind(proyectos))
        assertEquals("roles", Directory.kind(roles))
        assertNull(Directory.kind("hola;mundo\n1;2"))
        assertNull(Directory.kind(""))
    }

    @Test fun errores_conArchivoYLinea() {
        fun has(list: List<String>, vararg parts: String) =
            assertTrue("falta un error con ${parts.toList()} en $list", list.any { e -> parts.all { it in e } })
        has(errors(ro = roles + "Raro;OBRA|FINANCIERO;\n"), "roles.csv, línea 5", "FINANCIERO")
        has(errors(ro = roles + "Raro;;\n"), "roles.csv, línea 5", "faltan los componentes")
        has(errors(ro = roles + "Raro;SST;OBRA\n"), "roles.csv, línea 5", "plantilla")
        has(errors(ro = roles + "sst;OBRA;\n"), "roles.csv, línea 5", "repetido", "línea 3")
        has(errors(pe = personas + "1000000004;Dora;Cargo;Gerente;VIA 1;Contratista\n"), "personas.csv, línea 5", "rol «Gerente»")
        has(errors(pe = personas + "1.000.000.001;Otra Ana;Cargo;SST;VIA 1;Contratista\n"), "personas.csv, línea 5", "repetido", "línea 2")
        has(errors(pe = personas + "\n1000000004;Dora;Cargo;SST;PUENTE 9;Contratista\n"), "personas.csv, línea 6", "PUENTE 9")
        has(errors(pe = personas + "1,00E+09;Dora;Cargo;SST;VIA 1;Contratista\n"), "personas.csv, línea 5", "cédula")
        has(errors(pe = personas + "1000000004;;Cargo;SST;VIA 1;Contratista\n"), "personas.csv, línea 5", "nombre")
        has(errors(pe = personas + "1000000004;Dora;Cargo;SST;;Contratista\n"), "personas.csv, línea 5", "proyectos")
        has(errors(pe = personas + "1000000004;Dora;Cargo;SST;VIA 1;Proveedor\n"), "personas.csv, línea 5", "Proveedor")
        has(errors(pr = proyectos + "via 1;;;;;;\n"), "proyectos.csv, línea 4", "repetido")
        has(errors(pr = proyectos + "A/B;;;;;;\n"), "proyectos.csv, línea 4", "«/»")
        has(errors(pe = "nombre;rol;proyectos\nAna;SST;VIA 1\n"), "personas.csv", "columna «cedula»")
        has(errors(ro = ""), "roles.csv", "vacío")
        has(errors(pe = "cedula;nombre;cargo;rol;proyectos;empresa\n"), "personas.csv", "no tiene personas")
    }

    @Test(expected = IllegalArgumentException::class) fun armar_conErroresNoSePuede() {
        Directory.build(src(pe = personas + "1000000004;Dora;Cargo;Gerente;VIA 1;Contratista\n"), key, 0)
    }

    // ---------- archivo cifrado ----------

    @Test fun archivo_idaYVuelta() {
        val f = file()
        val ana = Directory.open(f, key, "1000000001")!!
        assertEquals("Ana Ejemplo", ana.name)
        assertEquals("Residente de obra", ana.cargo)
        assertEquals("Residente", ana.rol)
        assertEquals("Contratista", ana.empresa)
        assertFalse(ana.allProjects)
        assertEquals(listOf(Directory.Project("VIA 1", "C-1", "Vía", "Uno", "Inter", "Ent", "Calle 1")), ana.projects)
        assertEquals(listOf("OBRA", "COMPRA", "PMT"), ana.components)
        assertEquals("OBRA", ana.template)
        val carla = Directory.open(f, key, "1000000003")!!
        assertTrue(carla.allProjects)
        assertNull(carla.components)
        assertEquals(listOf("VIA 1", "PARQUE 2"), carla.projects.map { it.name })
        // La cédula se puede escribir con puntos o espacios.
        assertEquals(ana, Directory.open(f, key, " 1.000.000.001 "))
        val info = Directory.info(f)!!
        assertEquals(3, info.count)
        assertEquals(1234L, info.at)
    }

    @Test fun archivo_cedulaQueNoEstaOLlaveDeOtroEquipo_noAbre() {
        val f = file()
        assertNull(Directory.open(f, key, "1000000009"))
        assertNull(Directory.open(f, key, ""))
        val otra = Directory.teamKey("otro-token-0123456789abcdefghij")
        assertNull(Directory.open(f, otra, "1000000001"))
        assertTrue(Directory.matches(f, key))
        assertFalse(Directory.matches(f, otra))
    }

    @Test fun archivo_noDejaNadaALaVista() {
        val s = String(file(), Charsets.UTF_8)
        for (x in listOf("Ana Ejemplo", "Ejemplo", "1000000001", "VIA 1", "Residente", "Contratista")) assertFalse("se ve «$x»", x in s)
    }

    @Test fun archivo_laEntradaDeUnaPersonaNoSirveParaOtra() {
        // Alguien cambia de sitio dos entradas del archivo: ninguna abre (la llave y el identificador van atados a la cédula).
        val s = String(file(), Charsets.UTF_8)
        val j = org.json.JSONObject(s.substringAfter("\n"))
        val p = j.getJSONObject("p")
        val (a, b) = p.keys().asSequence().toList().take(2)
        val va = p.getString(a); p.put(a, p.getString(b)); p.put(b, va)
        val cambiado = ("BLD1\n" + j).toByteArray()
        assertNotNull(Directory.info(cambiado))
        assertTrue(listOf("1000000001", "1000000002", "1000000003").count { Directory.open(cambiado, key, it) != null } <= 1)
    }

    @Test fun archivo_noCompatible_seIgnora() {
        val f = file()
        assertNull(Directory.info("hola".toByteArray()))
        assertNull(Directory.info("<html>Dropbox</html>".toByteArray()))
        assertNull(Directory.info(String(f).replace("BLD1", "BLD2").toByteArray()))
        assertNull(Directory.info(String(f).replace("\"v\":1", "\"v\":2").toByteArray()))
        assertNull(Directory.info(f.copyOf(f.size / 2)))
        assertNull(Directory.info(ByteArray(Directory.MAX_BYTES + 1)))
        assertNull(Directory.open("hola".toByteArray(), key, "1000000001"))
        assertFalse(Directory.matches("hola".toByteArray(), key))
    }

    // ---------- acceso por rol ----------

    @Test fun rol_filtraComponentes() {
        val f = file()
        assertEquals(listOf("OBRA", "PMT", "COMPRA"), Directory.components(Directory.open(f, key, "1000000001")).map { it.key })
        assertEquals(listOf("SST"), Directory.components(Directory.open(f, key, "1000000002")).map { it.key })
        // TODOS, sin directorio o sin identidad: todo.
        assertEquals(Components.all, Directory.components(Directory.open(f, key, "1000000003")))
        assertEquals(Components.all, Directory.components(null))
    }

    @Test fun rol_componenteQueEstaVersionNoConoce_seIgnora() {
        val p = Directory.open(file(), key, "1000000002")!!.copy(components = listOf("SST", "FINANCIERO"))
        assertEquals(listOf("SST"), Directory.components(p).map { it.key })
    }

    @Test fun rol_filtraProyectos() {
        val f = file()
        val carpetas = listOf("Parque 2", "PUENTE 3", "vía 1")
        assertEquals(listOf("vía 1"), Directory.projects(Directory.open(f, key, "1000000001"), carpetas)) // sin tildes ni mayúsculas
        assertEquals(listOf("Parque 2", "vía 1"), Directory.projects(Directory.open(f, key, "1000000002"), carpetas))
        assertEquals(carpetas, Directory.projects(Directory.open(f, key, "1000000003"), carpetas)) // TODOS: también los que no están en proyectos.csv
        assertEquals(carpetas, Directory.projects(null, carpetas))
    }

    /** 0.33.1: con el código nuevo del equipo y el directorio todavía del viejo, llegaban los proyectos de toda la empresa. */
    @Test fun esperandoElDirectorio_soloLasCarpetasQueYaTenia() {
        val carpetas = listOf("Parque 2", "PUENTE 3", "vía 1")
        assertEquals(listOf("vía 1"), Directory.waiting(carpetas, listOf("VIA 1", "Una que ya no está"))); assertTrue(Directory.waiting(carpetas, emptyList()).isEmpty())
    }

    // ---------- enlace ----------

    @Test fun enlace_descargaDirecta() {
        assertEquals("https://www.dropbox.com/scl/fi/abc123/directorio.bld?rlkey=xyz&st=1&dl=1",
            Directory.downloadUrl(" https://www.dropbox.com/scl/fi/abc123/directorio.bld?rlkey=xyz&st=1&dl=0 "))
        assertEquals("https://www.dropbox.com/s/abc/directorio.bld?dl=1", Directory.downloadUrl("https://www.dropbox.com/s/abc/directorio.bld"))
        for (malo in listOf("", "hola", "http://www.dropbox.com/s/abc/d.bld", "https://dropbox.com.malo.co/s/abc", "https://malo.co/dropbox.com/x",
            "https://usuario@www.dropbox.com/s/abc", "file:///sdcard/x")) assertNull(malo, Directory.downloadUrl(malo))
    }

    // ---------- datos de ejemplo ----------

    // Los ejemplos viven solo en los assets (la copia que había en la documentación se borró el 2026-12-13).
    @Test fun ejemplo_sinErrores() {
        fun t(dir: String, n: String) = Csv.decode(File(dir, n).readBytes())
        val a = "src/main/assets/directorio-ejemplo"
        val s = Directory.read(t(a, "personas.csv"), t(a, "proyectos.csv"), t(a, "roles.csv"))
        assertEquals(emptyList<String>(), s.errors)
        assertTrue(s.people.size >= 6)
        assertTrue("solo personas inventadas", s.people.all { it.name.endsWith("Ejemplo") && it.cedula.startsWith("10000000") })
        val k = Directory.teamKey("ejemplo")
        val f = Directory.build(s, k, 0)
        assertTrue(s.people.all { Directory.open(f, k, it.cedula) != null })
        assertTrue("hay niveles distintos", s.people.map { Directory.components(Directory.open(f, k, it.cedula)).size }.distinct().size >= 3)
    }
}
