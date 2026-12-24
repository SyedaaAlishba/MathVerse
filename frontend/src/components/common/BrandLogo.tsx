import logoUrl from '../../assets/images/brand/progenesis-logo.png';

export interface BrandLogoProps {
  className?: string;
}

export function BrandLogo({ className = '' }: BrandLogoProps) {
  return (
    <img
      className={['brand-logo', className].filter(Boolean).join(' ')}
      src={logoUrl}
      alt="ProGenesis"
      width={128}
      height={64}
    />
  );
}
