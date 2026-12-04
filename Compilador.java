import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Guarda simbolos, valores semanticos y las salidas intermedias del programa.
public final class Compilador {
    public static final class Valor {
        public final String tipo;
        public final String infija;
        public final String prefija;
        public final String postfija;
        public final String lugar;
        public final String ubicacion;
        public final String operador;
        public final List<Valor> hijos;

        private Valor(String tipo, String infija, String prefija, String postfija,
                String lugar, String ubicacion, String operador, List<Valor> hijos) {
            this.tipo = tipo;
            this.infija = infija;
            this.prefija = prefija;
            this.postfija = postfija;
            this.lugar = lugar;
            this.ubicacion = ubicacion;
            this.operador = operador;
            this.hijos = new ArrayList<Valor>(hijos);
        }

        public String arbol() {
            if (operador == null) return infija;
            StringBuilder texto = new StringBuilder(operador).append('(');
            for (int indice = 0; indice < hijos.size(); indice++) {
                if (indice > 0) texto.append(", ");
                texto.append(hijos.get(indice).arbol());
            }
            return texto.append(')').toString();
        }
    }

    private static final class Simbolo {
        final String tipo;
        final int direccion;
        final int offset;
        int filas = 1;
        int columnas = 1;

        Simbolo(String tipo, int direccion, int offset) {
            this.tipo = tipo;
            this.direccion = direccion;
            this.offset = offset;
        }
    }

    private static final class Funcion {
        final String retorno;
        final List<String> parametros = new ArrayList<String>();
        boolean tieneRetorno;

        Funcion(String retorno) {
            this.retorno = retorno;
        }
    }

    // Estado de una compilacion: ambitos, pila semantica y listas de cada salida.
    private static final List<Map<String, Simbolo>> ambitos = new ArrayList<Map<String, Simbolo>>();
    private static final List<String[]> simbolosReporte = new ArrayList<String[]>();
    // FIND_PILA_SEMANTICA: pila LIFO de valores usada por operar y operarEspecial.
    private static final Deque<Valor> pilaSemantica = new ArrayDeque<Valor>();
    private static final List<String[]> cuadruplos = new ArrayList<String[]>();
    private static final List<String[]> triples = new ArrayList<String[]>();
    private static final Map<String, Integer> indicesTemporales = new LinkedHashMap<String, Integer>();
    // FIND_CODIGO_P: lista de instrucciones emitidas por carga, operaciones, saltos y accesos.
    private static final List<String> codigoP = new ArrayList<String>();
    private static final List<String> polaca = new ArrayList<String>();
    private static final List<String> expresiones = new ArrayList<String>();
    private static final Map<String, Funcion> funciones = new LinkedHashMap<String, Funcion>();
    private static final Map<String, Integer> iniciosFunciones = new LinkedHashMap<String, Integer>();
    private static int siguienteDireccion;
    private static int siguienteTemporal;
    private static int siguienteEtiqueta;
    private static int reservaMarco;
    private static int reservaPrincipal;
    private static int marcadorPrincipal = -1;
    private static String marcoActual = "global";

    private Compilador() { }

    // Limpia el estado para que dos archivos se puedan compilar sin compartir datos.
    public static void iniciar() {
        ambitos.clear();
        simbolosReporte.clear();
        pilaSemantica.clear();
        cuadruplos.clear();
        triples.clear();
        indicesTemporales.clear();
        codigoP.clear();
        polaca.clear();
        expresiones.clear();
        funciones.clear();
        iniciosFunciones.clear();
        siguienteDireccion = 0;
        siguienteTemporal = 0;
        siguienteEtiqueta = 0;
        reservaMarco = 0;
        reservaPrincipal = 0;
        marcadorPrincipal = -1;
        marcoActual = "global";
        entrarAmbito();
    }

    // Cada bloque agrega una tabla local para permitir nombres locales.
    public static void entrarAmbito() {
        ambitos.add(new LinkedHashMap<String, Simbolo>());
    }

    public static void salirAmbito() {
        if (ambitos.size() > 1) ambitos.remove(ambitos.size() - 1);
    }

    // FIND_TABLA_SIMBOLOS_DIRECCIONES: crea cada simbolo con tipo, direccion y offset.
    public static void declarar(String nombre, String tipo, int linea) {
        Map<String, Simbolo> actual = ambitos.get(ambitos.size() - 1);
        if (funciones.containsKey(nombre) || "principal".equalsIgnoreCase(nombre)) {
            error("El nombre '" + nombre + "' esta reservado en la linea " + linea);
        }
        if (actual.containsKey(nombre)) error("La variable '" + nombre + "' ya fue declarada en la linea " + linea);
        int offset = reservaMarco++;
        if ("principal".equals(marcoActual)) reservaPrincipal++;
        Simbolo simbolo = new Simbolo(tipo, siguienteDireccion++, offset);
        actual.put(nombre, simbolo);
        simbolosReporte.add(new String[] { nombre, tipo, String.valueOf(simbolo.direccion), marcoActual + "/" + offset });
        emitir("DECL", nombre, tipo, String.valueOf(simbolo.direccion));
    }

    // Reserva espacio consecutivo para todos los elementos de un vector.
    public static void declararEstructura(String nombre, String tipo, int tamano, int linea) {
        if (tamano < 1) error("El tamano del vector debe ser mayor que cero en la linea " + linea);
        declarar(nombre, tipo, linea);
        Simbolo simbolo = ambitos.get(ambitos.size() - 1).get(nombre);
        simbolo.filas = tamano;
        reservarAdicional(tamano - 1);
        simbolosReporte.set(simbolosReporte.size() - 1,
            new String[] { nombre, tipo + "[" + tamano + "]", String.valueOf(simbolo.direccion), marcoActual + "/" + simbolo.offset });
    }

    // Reserva una matriz en memoria lineal y conserva sus dimensiones para los indices.
    public static void declararMatriz(String nombre, String tipo, int filas, int columnas, int linea) {
        if (filas < 1 || columnas < 1) error("Las dimensiones de la matriz deben ser mayores que cero en la linea " + linea);
        long celdas = (long) filas * columnas;
        if (celdas > Integer.MAX_VALUE) error("La matriz excede el espacio de direcciones en la linea " + linea);
        declarar(nombre, tipo, linea);
        Simbolo simbolo = ambitos.get(ambitos.size() - 1).get(nombre);
        simbolo.filas = filas;
        simbolo.columnas = columnas;
        reservarAdicional((int) celdas - 1);
        simbolosReporte.set(simbolosReporte.size() - 1,
            new String[] { nombre, tipo + "[" + filas + "," + columnas + "]", String.valueOf(simbolo.direccion), marcoActual + "/" + simbolo.offset });
    }

    private static void reservarAdicional(int cantidad) {
        reservaMarco += cantidad;
        if ("principal".equals(marcoActual)) reservaPrincipal += cantidad;
    }

    // Busca desde el ambito mas interno y produce error si el nombre no existe.
    private static Simbolo buscarSimbolo(String nombre, int linea) {
        for (int indice = ambitos.size() - 1; indice >= 0; indice--) {
            Simbolo simbolo = ambitos.get(indice).get(nombre);
            if (simbolo != null) return simbolo;
        }
        error("La variable '" + nombre + "' no fue declarada antes de usarse en la linea " + linea);
        return null;
    }

    public static String tipoDe(String nombre, int linea) {
        return buscarSimbolo(nombre, linea).tipo;
    }

    public static void verificarIdentificador(String nombre, int linea) {
        if ("principal".equalsIgnoreCase(nombre) || funciones.containsKey(nombre)) {
            error("El nombre '" + nombre + "' esta reservado en la linea " + linea);
        }
    }

    public static int parsearDimension(String imagen, int linea) {
        try {
            return Integer.parseInt(imagen);
        } catch (NumberFormatException excepcion) {
            error("La dimension excede el rango permitido en la linea " + linea);
            return 0;
        }
    }

    // Verifica el tipo destino y genera la asignacion escalar en los formatos activos.
    // FIND_ASIGNACIONES: valida destino/tipo y emite la asignacion escalar.
    public static void asignar(String nombre, Valor valor, int linea) {
        Simbolo destino = buscarSimbolo(nombre, linea);
        verificarAsignable(destino.tipo, valor.tipo, linea);
        Valor convertido = convertir(valor, destino.tipo);
        emitir("=", convertido.lugar, "", nombre);
        registrarExpresion(valor);
        cargar(convertido);
        codigoP.add("STO " + destino.offset);
    }

    // Verifica el tipo y almacena un valor en una posicion indexada.
    public static void asignarElemento(Valor destino, Valor valor, int linea) {
        verificarAsignable(destino.tipo, valor.tipo, linea);
        cargar(convertir(valor, destino.tipo));
        codigoP.add("STOIND");
        emitir("STORE_INDEX", valor.lugar, "", destino.lugar.startsWith("@") ? destino.lugar.substring(1) : destino.lugar);
        registrarExpresion(valor);
    }

    // FIND_VARIABLES_CONSTANTES: registra variables en declarar y crea valores constantes literales.
    public static Valor literal(String imagen, String tipo) {
        return valorSimple(tipo, imagen, imagen, imagen, imagen, imagen);
    }

    public static Valor variable(String nombre, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        return valorSimple(simbolo.tipo, nombre, nombre, nombre, nombre, "@" + simbolo.offset);
    }

    // PILA SEMANTICA: extrae operandos tipados, comprueba la operacion y crea un temporal.
    // FIND_ARBOLES_EXPRESIONES: aqui se crean los nodos binarios con operador e hijos.
    // FIND_INFIJA: construye el operador entre operandos y conserva la agrupacion.
    // FIND_PREFIJA: coloca el operador antes de los operandos.
    // FIND_POSTFIJA: coloca el operador despues de los operandos.
    public static Valor operar(String operador, Valor izquierda, Valor derecha, int linea) {
        pilaSemantica.push(izquierda);
        pilaSemantica.push(derecha);
        Valor der = pilaSemantica.pop();
        Valor izq = pilaSemantica.pop();
        String tipo = tipoOperacion(operador, izq.tipo, der.tipo, linea);
        Valor izqIR = esNumerico(tipo) ? convertir(izq, tipo) : izq;
        Valor derIR = esNumerico(tipo) ? convertir(der, tipo) : der;
        String temporal = nuevoTemporal();
        emitir(operador, izqIR.lugar, derIR.lugar, temporal);
        cargar(izqIR);
        cargar(derIR);
        codigoP.add("OPR " + operador + " " + tipo);
        codigoP.add("STO " + temporal);
        List<Valor> hijos = new ArrayList<Valor>();
        hijos.add(izq);
        hijos.add(der);
        return new Valor(tipo, "(" + izq.infija + " " + operador + " " + der.infija + ")",
            operador + " " + izq.prefija + " " + der.prefija,
            izq.postfija + " " + der.postfija + " " + operador,
            temporal, temporal, operador, hijos);
    }

    // Comprueba operandos relacionales y devuelve un valor de tipo booleano.
    public static Valor comparar(String operador, Valor izquierda, Valor derecha, int linea) {
        verificarComparables(izquierda.tipo, derecha.tipo, linea);
        if (!"==".equals(operador) && !"!=".equals(operador)
                && (!esNumerico(izquierda.tipo) || !esNumerico(derecha.tipo))) {
            error("La comparacion " + operador + " requiere valores numericos en la linea " + linea);
        }
        String comun = esNumerico(izquierda.tipo) && esNumerico(derecha.tipo)
            ? tipoPromovido(izquierda.tipo, derecha.tipo) : izquierda.tipo;
        return operarEspecial(operador, convertir(izquierda, comun), convertir(derecha, comun), "booleano");
    }

    // Rechaza operadores logicos si cualquiera de sus operandos no es booleano.
    public static Valor logico(String operador, Valor izquierda, Valor derecha, int linea) {
        if (!"booleano".equals(izquierda.tipo) || !"booleano".equals(derecha.tipo)) {
            error("El operador logico requiere valores booleanos en la linea " + linea);
        }
        return operarEspecial(operador, izquierda, derecha, "booleano");
    }

    private static Valor operarEspecial(String operador, Valor izquierda, Valor derecha, String tipo) {
        pilaSemantica.push(izquierda);
        pilaSemantica.push(derecha);
        Valor der = pilaSemantica.pop();
        Valor izq = pilaSemantica.pop();
        String temporal = nuevoTemporal();
        emitir(operador, izq.lugar, der.lugar, temporal);
        cargar(izq);
        cargar(der);
        codigoP.add("OPR " + operador + " " + tipo);
        codigoP.add("STO " + temporal);
        List<Valor> hijos = new ArrayList<Valor>();
        hijos.add(izq);
        hijos.add(der);
        return new Valor(tipo, "(" + izq.infija + " " + operador + " " + der.infija + ")",
            operador + " " + izq.prefija + " " + der.prefija,
            izq.postfija + " " + der.postfija + " " + operador,
            temporal, temporal, operador, hijos);
    }

    // Genera la carga del valor y la instruccion de salida.
    public static void escribir(Valor valor) {
        registrarExpresion(valor);
        cargar(valor);
        codigoP.add("OPR escribir");
        emitir("WRITE", valor.lugar, "", "");
    }

    // Valida la variable de destino y genera la instruccion de entrada.
    public static void leer(String nombre, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        codigoP.add("OPR leer");
        codigoP.add("STO " + simbolo.offset);
        emitir("READ", "", "", nombre);
    }

    // Comprueba el tipo del vector y genera la lectura de una posicion.
    public static Valor elemento(String nombre, Valor indice, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        if (!simbolo.tipo.startsWith("vector<")) error("La variable '" + nombre + "' no es un vector en la linea " + linea);
        if (!esEntero(indice.tipo)) error("El indice del vector debe ser entero en la linea " + linea);
        String tipo = simbolo.tipo.substring(7, simbolo.tipo.length() - 1);
        String lugar = nombre + "[" + indice.lugar + "]";
        direccionVector(nombre, indice, simbolo);
        codigoP.add("IND");
        String temporal = nuevoTemporal();
        codigoP.add("STO " + temporal);
        emitir("LOAD_INDEX", lugar, indice.lugar, temporal);
        return valorSimple(tipo, lugar, lugar, lugar, temporal, temporal);
    }

    // Prepara una posicion de vector como destino de asignacion.
    public static Valor destinoElemento(String nombre, Valor indice, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        if (!simbolo.tipo.startsWith("vector<")) error("La variable '" + nombre + "' no es un vector en la linea " + linea);
        if (!esEntero(indice.tipo)) error("El indice del vector debe ser entero en la linea " + linea);
        String tipo = simbolo.tipo.substring(7, simbolo.tipo.length() - 1);
        String lugar = nombre + "[" + indice.lugar + "]";
        direccionVector(nombre, indice, simbolo);
        return valorSimple(tipo, lugar, lugar, lugar, "@" + lugar, "@" + lugar);
    }

    // Comprueba dimensiones y genera la lectura de una posicion de matriz.
    public static Valor elementoMatriz(String nombre, Valor fila, Valor columna, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        if (!simbolo.tipo.startsWith("matriz<")) error("La variable '" + nombre + "' no es una matriz en la linea " + linea);
        if (!esEntero(fila.tipo) || !esEntero(columna.tipo)) error("Los indices de la matriz deben ser enteros en la linea " + linea);
        String tipo = simbolo.tipo.substring(7, simbolo.tipo.length() - 1);
        String lugar = nombre + "[" + fila.lugar + "," + columna.lugar + "]";
        direccionMatriz(simbolo, fila, columna);
        codigoP.add("IND");
        String temporal = nuevoTemporal();
        codigoP.add("STO " + temporal);
        emitir("LOAD_INDEX", lugar, "", temporal);
        return valorSimple(tipo, lugar, lugar, lugar, temporal, temporal);
    }

    // Prepara una posicion de matriz como destino de asignacion.
    public static Valor destinoElementoMatriz(String nombre, Valor fila, Valor columna, int linea) {
        Simbolo simbolo = buscarSimbolo(nombre, linea);
        if (!simbolo.tipo.startsWith("matriz<")) error("La variable '" + nombre + "' no es una matriz en la linea " + linea);
        if (!esEntero(fila.tipo) || !esEntero(columna.tipo)) error("Los indices de la matriz deben ser enteros en la linea " + linea);
        String tipo = simbolo.tipo.substring(7, simbolo.tipo.length() - 1);
        String lugar = nombre + "[" + fila.lugar + "," + columna.lugar + "]";
        direccionMatriz(simbolo, fila, columna);
        return valorSimple(tipo, lugar, lugar, lugar, "@" + lugar, "@" + lugar);
    }

    // FUNCIONES: registra el tipo de retorno y el inicio de su codigo P.
    public static void registrarFuncion(String nombre, String tipoRetorno, int linea) {
        if ("principal".equalsIgnoreCase(nombre) || !ambitos.isEmpty() && ambitos.get(0).containsKey(nombre)) {
            error("El nombre '" + nombre + "' ya esta ocupado en la linea " + linea);
        }
        if (funciones.containsKey(nombre)) error("La funcion '" + nombre + "' ya fue declarada en la linea " + linea);
        funciones.put(nombre, new Funcion(tipoRetorno));
        simbolosReporte.add(new String[] { nombre, "funcion->" + tipoRetorno, "-", "-" });
        emitir("FUNC", nombre, tipoRetorno, "");
        codigoP.add("ENT " + nombre);
        iniciosFunciones.put(nombre, codigoP.size() - 1);
        reservaMarco = 0;
        marcoActual = nombre;
    }

    // Comprueba y agrega cada parametro a la firma y al marco de la funcion.
    public static void agregarParametro(String funcion, String tipo, String nombre, int linea) {
        Funcion firma = funciones.get(funcion);
        if (firma == null) error("La funcion '" + funcion + "' no existe en la linea " + linea);
        firma.parametros.add(tipo);
        declarar(nombre, tipo, linea);
        emitir("PARAM", nombre, tipo, "");
        codigoP.add("PAR " + buscarSimbolo(nombre, linea).offset);
    }

    // Verifica el tipo de retorno y genera el cierre con valor de la funcion.
    public static void retornar(String funcion, Valor valor, int linea) {
        Funcion firma = funciones.get(funcion);
        if (firma == null) error("La funcion '" + funcion + "' no esta declarada en la linea " + linea);
        if ("vacio".equals(firma.retorno)) error("El procedimiento no puede retornar un valor en la linea " + linea);
        verificarAsignable(firma.retorno, valor.tipo, linea);
        firma.tieneRetorno = true;
        registrarExpresion(valor);
        cargar(convertir(valor, firma.retorno));
        codigoP.add("OPR RET");
        emitir("RET", valor.lugar, "", funcion);
    }

    // Genera un retorno sin valor, permitido solo en procedimientos.
    public static void retornarVacio(String funcion, int linea) {
        Funcion firma = funciones.get(funcion);
        if (firma != null && !"vacio".equals(firma.retorno)) error("La funcion debe retornar un valor en la linea " + linea);
        if (firma != null) firma.tieneRetorno = true;
        codigoP.add("OPR RET");
        emitir("RET", "", "", funcion);
    }

    // Verifica que una funcion tenga retorno y finaliza su marco de Codigo P.
    public static void finalizarFuncion(String funcion, int linea) {
        Funcion firma = funciones.get(funcion);
        if (firma != null && !"vacio".equals(firma.retorno) && !firma.tieneRetorno) {
            error("La funcion '" + funcion + "' debe retornar un valor en la linea " + linea);
        }
        emitir("ENDFUNC", funcion, "", "");
        if (firma == null || !firma.tieneRetorno) codigoP.add("OPR RET");
        Integer inicio = iniciosFunciones.get(funcion);
        if (inicio != null && reservaMarco > 0) codigoP.set(inicio, "ENT " + funcion + " INT " + reservaMarco);
        codigoP.add("END " + funcion);
        reservaMarco = 0;
        marcoActual = "global";
    }

    public static Valor llamar(String nombre, List<Valor> argumentos, int linea) {
        Valor resultado = emitirLlamada(nombre, argumentos, linea);
        if ("vacio".equals(resultado.tipo)) error("Un procedimiento no puede usarse como expresion en la linea " + linea);
        return resultado;
    }

    public static void llamarProcedimiento(String nombre, List<Valor> argumentos, int linea) {
        Valor resultado = emitirLlamada(nombre, argumentos, linea);
        if (!"vacio".equals(resultado.tipo)) error("La funcion requiere usarse como expresion en la linea " + linea);
    }

    private static Valor emitirLlamada(String nombre, List<Valor> argumentos, int linea) {
        Funcion firma = funciones.get(nombre);
        if (firma == null) error("La funcion '" + nombre + "' no fue declarada antes de usarse en la linea " + linea);
        if (firma.parametros.size() != argumentos.size()) error("Cantidad incorrecta de argumentos para '" + nombre + "' en la linea " + linea);
        StringBuilder infija = new StringBuilder(nombre).append('(');
        StringBuilder prefija = new StringBuilder("CALL ").append(nombre);
        StringBuilder postfija = new StringBuilder();
        for (int indice = 0; indice < argumentos.size(); indice++) {
            Valor argumento = argumentos.get(indice);
            verificarAsignable(firma.parametros.get(indice), argumento.tipo, linea);
            argumento = convertir(argumento, firma.parametros.get(indice));
            if (indice > 0) infija.append(", ");
            infija.append(argumento.infija);
            prefija.append(' ').append(argumento.prefija);
            if (postfija.length() > 0) postfija.append(' ');
            postfija.append(argumento.postfija);
            cargar(argumento);
            emitir("ARG", argumento.lugar, String.valueOf(indice), nombre);
            codigoP.add("ARG " + indice);
        }
        infija.append(')');
        if (postfija.length() > 0) postfija.append(' ');
        postfija.append("CALL ").append(nombre);
        String resultado = "vacio".equals(firma.retorno) ? "" : nuevoTemporal();
        emitir("CALL", nombre, String.valueOf(argumentos.size()), resultado);
        Integer inicio = iniciosFunciones.get(nombre);
        codigoP.add("CAL " + (inicio == null ? nombre : inicio) + " " + argumentos.size());
        if (!resultado.isEmpty()) codigoP.add("STO " + resultado);
        return new Valor(firma.retorno, infija.toString(), prefija.toString(), postfija.toString(),
            resultado, resultado, "CALL " + nombre, argumentos);
    }

    // Abre el marco principal antes de traducir sus declaraciones.
    public static void iniciarPrincipal() {
        reservaMarco = 0;
        reservaPrincipal = 0;
        marcoActual = "principal";
        marcadorPrincipal = codigoP.size();
        codigoP.add("INT PRINCIPAL 0");
    }

    public static void finalizarPrincipal() {
        if (marcadorPrincipal >= 0) codigoP.set(marcadorPrincipal, "INT PRINCIPAL " + reservaPrincipal);
        reservaMarco = 0;
    }

    // Las etiquetas permiten conectar saltos de condicionales y ciclos.
    public static int nuevaEtiqueta() {
        return siguienteEtiqueta++;
    }

    public static void etiqueta(int numero) {
        codigoP.add("L" + numero + ":");
        emitir("LABEL", "L" + numero, "", "");
    }

    public static void saltoSiFalso(Valor condicion, int destino, int linea) {
        validarCondicion(condicion, linea);
        registrarExpresion(condicion);
        cargar(condicion);
        codigoP.add("JPC L" + destino);
        emitir("JPC", "", "", "L" + destino);
    }

    public static void validarCondicion(Valor condicion, int linea) {
        exigirBooleano(condicion, linea);
    }

    // Genera un salto incondicional para cerrar ramas o repetir ciclos.
    public static void salto(int destino) {
        codigoP.add("JMP L" + destino);
        emitir("JMP", "", "", "L" + destino);
    }

    // FIND_NOTACION_POLACA: agrega la forma prefija al flujo Polaca que se imprime en el reporte, no es carne
    public static void registrarExpresion(Valor valor) {
        expresiones.add("Arbol: " + valor.arbol());
        expresiones.add("Infija: " + valor.infija);
        expresiones.add("Prefija: " + valor.prefija);
        expresiones.add("Postfija: " + valor.postfija);
        polaca.add(valor.prefija);
    }

    // Imprime reportes en secciones legibles, con columnas ajustadas al contenido.
    public static void imprimirReporte() {
        List<String[]> filasSimbolos = new ArrayList<String[]>();
        for (String[] entrada : simbolosReporte) {
            filasSimbolos.add(new String[] { entrada[0], entrada[1], entrada[2], entrada[3] });
        }
        imprimirTabla("Tabla de simbolos y direcciones",
            new String[] { "Nombre", "Tipo", "Dir. global", "Marco / offset" }, filasSimbolos);

        imprimirExpresiones();
        imprimirLista("Notacion polaca (prefija)", "Expresion", polaca);
        imprimirLista("Codigo P", "Instruccion", codigoP);

        List<String[]> filasTriples = new ArrayList<String[]>();
        for (int indice = 0; indice < triples.size(); indice++) {
            String[] fila = triples.get(indice);
            filasTriples.add(new String[] { String.valueOf(indice), fila[0], fila[1], fila[2] });
        }
        imprimirTabla("Triples", new String[] { "#", "Operador", "Argumento 1", "Argumento 2" }, filasTriples);

        imprimirTabla("Cuadruplos",
            new String[] { "Operador", "Argumento 1", "Argumento 2", "Resultado" }, cuadruplos);
    }

    // FIND_ERRORES_SEMANTICOS: centraliza el diagnostico lanzado por las validaciones.
    public static void error(String mensaje) {
        throw new IllegalArgumentException("Error semantico: " + mensaje);
    }

    private static Valor valorSimple(String tipo, String infija, String prefija, String postfija,
            String lugar, String ubicacion) {
        return new Valor(tipo, infija, prefija, postfija, lugar, ubicacion, null, new ArrayList<Valor>());
    }

    private static void verificarAsignable(String destino, String origen, int linea) {
        if (destino.equals(origen)) return;
        if (esNumerico(destino) && esNumerico(origen) && rango(origen) <= rango(destino)) return;
        error("No se puede asignar " + origen + " a " + destino + " en la linea " + linea);
    }

    // FIND_TIPOS_EXPRESIONES: infiere tipo aritmetico y rechaza operandos incompatibles.
    private static String tipoOperacion(String operador, String izquierda, String derecha, int linea) {
        if ("+".equals(operador) && ("cadena".equals(izquierda) || "cadena".equals(derecha))) {
            if (izquierda.startsWith("vector<") || izquierda.startsWith("matriz<")
                    || derecha.startsWith("vector<") || derecha.startsWith("matriz<")) {
                error("No se pueden concatenar estructuras completas en la linea " + linea);
            }
            return "cadena";
        }
        if (esNumerico(izquierda) && esNumerico(derecha)) {
            if ("%".equals(operador) && (rango(izquierda) > rango("largo") || rango(derecha) > rango("largo"))) {
                error("El operador % requiere enteros en la linea " + linea);
            }
            String promovido = tipoPromovido(izquierda, derecha);
            return "/".equals(operador) && rango(promovido) < rango("flotante") ? "flotante" : promovido;
        }
        error("Tipos incompatibles en operacion " + operador + " en la linea " + linea);
        return "error";
    }

    // Limita comparaciones a tipos iguales o a operandos numericos compatibles.
    private static void verificarComparables(String izquierda, String derecha, int linea) {
        if (izquierda.startsWith("vector<") || izquierda.startsWith("matriz<")
                || derecha.startsWith("vector<") || derecha.startsWith("matriz<")) {
            error("No se pueden comparar estructuras completas en la linea " + linea);
        }
        if (izquierda.equals(derecha) || esNumerico(izquierda) && esNumerico(derecha)) return;
        error("No se pueden comparar " + izquierda + " y " + derecha + " en la linea " + linea);
    }

    private static void exigirBooleano(Valor valor, int linea) {
        if (!"booleano".equals(valor.tipo)) error("La condicion debe ser booleana en la linea " + linea);
    }

    private static boolean esNumerico(String tipo) {
        return "entero".equals(tipo) || "flotante".equals(tipo) || "doble".equals(tipo)
            || "largo".equals(tipo) || "corto".equals(tipo);
    }

    private static boolean esEntero(String tipo) {
        return "entero".equals(tipo) || "largo".equals(tipo) || "corto".equals(tipo);
    }

    private static int rango(String tipo) {
        if ("corto".equals(tipo)) return 0;
        if ("entero".equals(tipo)) return 1;
        if ("largo".equals(tipo)) return 2;
        if ("flotante".equals(tipo)) return 3;
        if ("doble".equals(tipo)) return 4;
        return -1;
    }

    private static String tipoPromovido(String izquierda, String derecha) {
        return rango(izquierda) >= rango(derecha) ? izquierda : derecha;
    }

    // Emite una conversion numerica explicita cuando el destino amplia el tipo.
    private static Valor convertir(Valor valor, String destino) {
        if (valor.tipo.equals(destino) || !esNumerico(valor.tipo) || !esNumerico(destino)) return valor;
        String temporal = nuevoTemporal();
        emitir("CONV", valor.lugar, destino, temporal);
        cargar(valor);
        codigoP.add("CONV " + destino);
        codigoP.add("STO " + temporal);
        return valorSimple(destino, valor.infija, valor.prefija, valor.postfija, temporal, temporal);
    }

    private static String nuevoTemporal() {
        return "t" + siguienteTemporal++;
    }

    // Traduce un literal, variable o temporal a una instruccion de carga P.
    private static void cargar(Valor valor) {
        if (valor.ubicacion.matches("t[0-9]+")) codigoP.add("LDV " + valor.ubicacion);
        else if (valor.ubicacion.startsWith("@")) codigoP.add("LOD " + valor.ubicacion.substring(1));
        else if (valor.ubicacion.startsWith("\"")) codigoP.add("LDC " + valor.ubicacion);
        else if (esLiteral(valor.ubicacion)) codigoP.add("LDC " + valor.ubicacion);
        else codigoP.add("LOD " + valor.ubicacion);
    }

    private static boolean esLiteral(String texto) {
        return texto.matches("-?[0-9]+(\\.[0-9]+)?") || "verdadero".equalsIgnoreCase(texto)
            || "falso".equalsIgnoreCase(texto);
    }

    private static void direccionVector(String nombre, Valor indice, Simbolo simbolo) {
        emitir("BOUNDS", indice.lugar, String.valueOf(simbolo.filas), "");
        codigoP.add("LDA " + simbolo.offset);
        cargar(indice);
        codigoP.add("CHK " + simbolo.filas);
        codigoP.add("IXA");
        emitir("INDEX", nombre, indice.lugar, nombre + "[" + indice.lugar + "]");
    }

    // Calcula el desplazamiento row-major y comprueba los dos limites de la matriz.
    private static void direccionMatriz(Simbolo simbolo, Valor fila, Valor columna) {
        emitir("BOUNDS", fila.lugar, String.valueOf(simbolo.filas), "");
        emitir("BOUNDS", columna.lugar, String.valueOf(simbolo.columnas), "");
        cargar(fila);
        codigoP.add("CHK " + simbolo.filas);
        codigoP.add("LDC " + simbolo.columnas);
        codigoP.add("OPR * entero");
        String filaBase = nuevoTemporal();
        codigoP.add("STO " + filaBase);
        codigoP.add("LDV " + filaBase);
        cargar(columna);
        codigoP.add("CHK " + simbolo.columnas);
        codigoP.add("OPR + entero");
        String desplazamiento = nuevoTemporal();
        codigoP.add("STO " + desplazamiento);
        codigoP.add("LDA " + simbolo.offset);
        codigoP.add("LDV " + desplazamiento);
        codigoP.add("IXA");
        emitir("INDEX2", "base=" + simbolo.offset, desplazamiento, "");
    }

    // FIND_TRIPLES: crea una fila con referencias a resultados anteriores por indice.
    // FIND_CUADRUPLOS: crea una fila con operador, operandos y resultado.
    private static void emitir(String operador, String argumento1, String argumento2, String resultado) {
        cuadruplos.add(new String[] { operador, argumento1, argumento2, resultado });
        String refA = referenciaTriple(argumento1);
        String refB = referenciaTriple(argumento2);
        int indice = triples.size();
        triples.add(new String[] { operador, refA, refB });
        if (resultado.matches("t[0-9]+")) indicesTemporales.put(resultado, indice);
    }

    private static String referenciaTriple(String argumento) {
        Integer indice = indicesTemporales.get(argumento);
        return indice == null ? argumento : "(" + indice + ")";
    }

    private static void imprimirExpresiones() {
        imprimirEncabezado("Notaciones de expresiones");
        if (expresiones.isEmpty()) {
            imprimir("  (sin expresiones)");
            return;
        }
        for (int inicio = 0; inicio < expresiones.size(); inicio += 4) {
            imprimir("");
            imprimir("  Expresion " + String.format("%02d", inicio / 4 + 1));
            int fin = Math.min(inicio + 4, expresiones.size());
            for (int indice = inicio; indice < fin; indice++) {
                String expresion = expresiones.get(indice);
                int separador = expresion.indexOf(':');
                if (separador >= 0) {
                    imprimir("    " + String.format("%-9s", expresion.substring(0, separador))
                        + expresion.substring(separador + 1).trim());
                } else {
                    imprimir("    " + expresion);
                }
            }
        }
    }

    private static void imprimirLista(String titulo, String encabezado, List<String> elementos) {
        List<String[]> filas = new ArrayList<String[]>();
        for (int indice = 0; indice < elementos.size(); indice++) {
            filas.add(new String[] { String.valueOf(indice), elementos.get(indice) });
        }
        imprimirTabla(titulo, new String[] { "#", encabezado }, filas);
    }

    private static void imprimirTabla(String titulo, String[] encabezados, List<String[]> filas) {
        imprimirEncabezado(titulo);
        if (filas.isEmpty()) {
            imprimir("  (sin datos)");
            return;
        }

        int[] anchos = new int[encabezados.length];
        for (int columna = 0; columna < encabezados.length; columna++) {
            anchos[columna] = encabezados[columna].length();
        }
        for (String[] fila : filas) {
            for (int columna = 0; columna < anchos.length; columna++) {
                if (columna < fila.length && fila[columna] != null) {
                    anchos[columna] = Math.max(anchos[columna], fila[columna].length());
                }
            }
        }

        imprimirBorde(anchos);
        imprimirFila(encabezados, anchos);
        imprimirBorde(anchos);
        for (String[] fila : filas) imprimirFila(fila, anchos);
        imprimirBorde(anchos);
    }

    private static void imprimirEncabezado(String titulo) {
        imprimir("");
        imprimir("=== " + titulo + " ===");
    }

    private static void imprimirBorde(int[] anchos) {
        StringBuilder borde = new StringBuilder("+");
        for (int ancho : anchos) {
            for (int indice = 0; indice < ancho + 2; indice++) borde.append('-');
            borde.append('+');
        }
        imprimir(borde.toString());
    }

    private static void imprimirFila(String[] valores, int[] anchos) {
        StringBuilder fila = new StringBuilder("|");
        for (int columna = 0; columna < anchos.length; columna++) {
            String valor = columna < valores.length && valores[columna] != null ? valores[columna] : "";
            fila.append(' ').append(String.format("%-" + anchos[columna] + "s", valor)).append(" |");
        }
        imprimir(fila.toString());
    }

    // Normaliza acentos y reemplaza caracteres no ASCII en toda salida del compilador.
    private static void imprimir(String texto) {
        String base = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        StringBuilder ascii = new StringBuilder(base.length());
        for (int indice = 0; indice < base.length(); indice++) {
            char caracter = base.charAt(indice);
            ascii.append(caracter <= 127 ? caracter : '?');
        }
        System.out.println(ascii.toString());
    }

    public static void imprimirMensaje(String texto) {
        imprimir("");
        imprimir("--- " + texto + " ---");
    }
}