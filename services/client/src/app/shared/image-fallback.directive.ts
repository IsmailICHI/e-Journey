import { Directive, ElementRef, HostListener, Input } from '@angular/core';

@Directive({
  selector: 'img[appImageFallback]',
  standalone: true
})
export class ImageFallbackDirective {
  @Input() appImageFallback = '/travelnoimage.jpeg';

  private fallbackApplied = false;

  constructor(private readonly element: ElementRef<HTMLImageElement>) {}

  @HostListener('error')
  useFallback(): void {
    if (this.fallbackApplied) {
      return;
    }

    this.fallbackApplied = true;
    const image = this.element.nativeElement;
    image.alt = 'No travel image available';
    // A remote URL can fail because it is expired, blocked, or serves HTML
    // instead of an image. Clear responsive sources too so they cannot keep
    // overriding the local placeholder.
    image.removeAttribute('srcset');
    image.removeAttribute('sizes');
    image.setAttribute('src', this.appImageFallback || '/travelnoimage.jpeg');
  }
}
