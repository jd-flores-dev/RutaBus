package pe.edu.reservas.web;

import java.util.Map;
import org.springframework.web.bind.annotation.*;
import pe.edu.reservas.laboratorio.ServicioLaboratorio;
import pe.edu.reservas.laboratorio.ModeloLaboratorio.Resultado;

@RestController
@RequestMapping("/api/laboratorio")
public class LaboratorioController {
    private final ServicioLaboratorio laboratorio;
    public LaboratorioController(ServicioLaboratorio laboratorio) { this.laboratorio = laboratorio; }
    @GetMapping public Map<String, Object> estado() { return laboratorio.estado(); }
    @PostMapping("/{escenario}") public Resultado ejecutar(@PathVariable String escenario) { return laboratorio.ejecutar(escenario); }
}
