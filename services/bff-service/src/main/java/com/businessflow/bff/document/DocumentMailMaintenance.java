package com.businessflow.bff.document;

import java.io.PrintStream;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Offline, operator-controlled reconciliation. Does not start Spring or SMTP.
 * Requires exclusive custody of a previously backed-up embedded H2 file.
 */
public final class DocumentMailMaintenance {
    private DocumentMailMaintenance() {}

    public static void main(String[] args) {
        int status = run(args, System.out, System.err);
        if (status != 0) System.exit(status);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length < 3 || !"--writers-stopped".equals(args[0])) {
            return usage(err);
        }
        String action = args[1];
        if (!("list".equals(action) && args.length == 3
                || "resolve".equals(action) && args.length == 7)) {
            return usage(err);
        }
        try {
            Path db = Path.of(args[2]).normalize();
            // No arbitrary JDBC parameters, network databases or new database.
            if (!db.isAbsolute() || db.toString().contains(";")
                    || db.toString().endsWith(".mv.db")) {
                throw new IllegalArgumentException("Ruta inválida");
            }
            var history = new DocumentMailHistory("jdbc:h2:file:" + db + ";IFEXISTS=TRUE");
            if ("list".equals(action)) {
                for (var p : history.offlinePending()) {
                    out.printf("%s %s %s %s %s %s %s%n", p.attemptId(), p.documentKind(), p.documentId(),
                            p.state(), p.startedAt(), p.finishedAt() == null ? "-" : p.finishedAt(),
                            p.messageId() == null ? "-" : p.messageId());
                }
            } else {
                history.offlineReconcile(UUID.fromString(args[3]),
                        DocumentMailHistory.Resolution.valueOf(args[4]), args[5], args[6]);
                out.println("Reconciliación registrada. No se envió ningún correo.");
            }
            return 0;
        } catch (DocumentMailHistory.HistoryConflict ex) {
            err.println("No se modificó el intento: " + ex.getMessage());
            return 3;
        } catch (IllegalArgumentException ex) {
            err.println("Argumentos inválidos; se requiere ruta local absoluta, decisión y evidencia válidas.");
            return 2;
        } catch (SQLException ex) {
            // Do not expose SQL, filesystem paths or evidence in diagnostic output.
            err.println("No se pudo acceder al historial o completar la operación. Verifica el respaldo y el estado de la base antes de repetir.");
            return 4;
        }
    }

    private static int usage(PrintStream err) {
        err.println("Uso: --writers-stopped list <ruta H2 sin .mv.db>");
        err.println("  o: --writers-stopped resolve <ruta H2> <UUID> <PROVIDER_ACCEPTED|PROVIDER_NOT_ACCEPTED> <operador> <referencia>");
        err.println("Detén todos los escritores BFF y respalda el historial antes de ejecutar.");
        return 2;
    }
}
