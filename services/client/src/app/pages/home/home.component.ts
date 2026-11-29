import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { NavbarComponent } from '../../shared/navbar/navbar.component';

export interface Destination {
  city: string;
  country: string;
  subtitle: string;
  image: string;
  tag: string;
}

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [CommonModule, NavbarComponent, RouterLink],
  templateUrl: './home.component.html'
})
export class HomeComponent {
  destinations: Destination[] = [
    {
      city: 'Los Angeles',
      country: 'United States',
      subtitle: 'Griffith Observatory & Twilight Skyline',
      image: 'https://images.unsplash.com/photo-1580655653885-65763b2597d0?q=80&w=1000',
      tag: 'CITY ESCAPE'
    },
    {
      city: 'Marrakesh',
      country: 'Morocco',
      subtitle: '36 Hours in the Red Oasis',
      image: 'https://images.unsplash.com/photo-1597212618440-806262de4f6b?q=80&w=1000',
      tag: 'CULTURAL GETAWAY'
    },
    {
      city: 'Santorini',
      country: 'Greece',
      subtitle: 'Aegean Coastal Estate & Sunsets',
      image: 'https://images.unsplash.com/photo-1570077188670-e3a8d69ac5ff?q=80&w=1000',
      tag: 'ISLAND RETREAT'
    },
    {
      city: 'Tokyo',
      country: 'Japan',
      subtitle: 'Neon Skyline & Minimalist Architecture',
      image: 'https://images.unsplash.com/photo-1503899036084-c55cdd92da26?q=80&w=1000',
      tag: 'CITY DISCOVERY'
    }
  ];
}