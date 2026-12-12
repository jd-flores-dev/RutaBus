package pe.edu.reservas.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import pe.edu.reservas.laboratorio.ServicioLaboratorio;
import pe.edu.reservas.laboratorio.ModeloLaboratorio.Resultado;

@RestController
@RequestMapping("/api/laboratorio")
@Tag(name = "Laboratorio de concurrencia", description = "Seis demostraciones aisladas; fijas en reservas-1 detrás de Nginx")
public class LaboratorioController {
    private final ServicioLaboratorio laboratorio;
    public LaboratorioController(ServicioLaboratorio laboratorio) { this.laboratorio = laboratorio; }
    @Operation(summary = "Escenarios disponibles y si hay uno en curso")
    @GetMapping public Map<String, Object> estado() { return laboratorio.estado(); }
    @Operation(summary = "Ejecuta un escenario y devuelve su resultado y su línea de tiempo")
    @PostMapping("/{escenario}") public Resultado ejecutar(@PathVariable String escenario) { return laboratorio.ejecutar(escenario); }
}
