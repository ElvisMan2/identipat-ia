import { Routes } from '@angular/router';

export const routes: Routes = [
	{ path: 'registro', children: [] },
	{ path: 'iniciar-sesion', children: [] },
	{ path: 'predicciones', children: [] },
	{ path: 'panel-administrador', children: [] },
	{ path: '**', children: [] }
];
